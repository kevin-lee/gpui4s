//! A text field with one line: it connects the [`Editor`] with the keys, the mouse, the Input Method
//! Editor (IME) and the clipboard of GPUI, and draws the line.
//!
//! The app owns the text. The field shows each change of a person at once, and sends it to Scala with a
//! number. Scala answers only when the app wants a different text, with the number of the last change
//! that it knows. So a text for an older change is ignored: Scala then answers the newer change too, and
//! no typed character is lost. While the IME has text that is not finished, the answer waits, because a
//! different text would confuse the IME.
//!
//! macOS often types a Korean syllable with no mark that it is not finished: `ㅎ`, then `하` in its place,
//! then `한`. The field takes one Korean letter or syllable as not finished until the next text, another
//! key, a click or the loss of the focus.
//!
//! A key that the field uses goes to no node of the app, see [`FieldHost::field_takes_key`].

use std::ops::Range;

use gpui::{
    App, Bounds, ClipboardItem, ContentMask, DispatchPhase, Element, ElementId, FocusHandle,
    GlobalElementId, InputHandler, InspectorElementId, Keystroke, LayoutId, MouseButton,
    MouseDownEvent, MouseMoveEvent, MouseUpEvent, Pixels, Point, ShapedLine, SharedString, Style,
    TextAlign, TextRun, UTF16Selection, UnderlineStyle, Window, fill, point, px, relative, rgba,
    size,
};

use crate::editor::{Editor, Movement};
use crate::protocol::{NodeId, TextRevision, TextUpdate};
use crate::tree::FieldText;

const CURSOR_WIDTH: Pixels = px(1.5);
/// Red, green, blue and alpha. The text shows through it.
const SELECTION_COLOR: u32 = 0x3390_ff50;
const PLACEHOLDER_OPACITY: f32 = 0.5;

/// What the shim keeps for a text field between the frames.
#[derive(Default)]
pub(crate) struct Field {
    editor: Editor,
    revision: TextRevision,
    /// The text of the model that waits until the IME is done.
    held: Option<(TextUpdate, String)>,
    /// How far the line moved to the left, so that the cursor shows.
    scroll: Pixels,
    /// The line of the last frame, and its place.
    drawn: Option<(ShapedLine, Bounds<Pixels>)>,
    /// A mouse button went down in the field and is still down.
    is_selecting: bool,
    pub focus: Option<FocusHandle>,
    /// The field had the focus, so its cursor and its undo can be different from the ones of a new field.
    pub is_used: bool,
}

/// The unfinished text that a field had.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Finished {
    Nothing,
    /// A Korean syllable that the platform did not mark.
    Unmarked,
    /// The platform has the text too, so it must forget it.
    Marked,
}

/// A change that Scala must know.
pub(crate) struct Changed {
    pub revision: TextRevision,
    pub text: String,
}

impl Field {
    pub fn editor(&self) -> &Editor {
        &self.editor
    }

    /// Runs a change of a person.
    fn change(&mut self, change: impl FnOnce(&mut Editor)) -> Option<Changed> {
        let before = self.editor.text().to_owned();
        change(&mut self.editor);
        if self.editor.text() == before {
            self.show_held();
            None
        } else {
            self.revision.0 += 1;
            // Scala answers this change too.
            self.held = None;
            Some(Changed {
                revision: self.revision,
                text: self.editor.text().to_owned(),
            })
        }
    }

    /// Shows the text of the model.
    pub fn set_text(&mut self, new: FieldText) {
        if new.revision >= self.revision {
            self.held = Some((new.update, new.text));
            self.show_held();
        }
    }

    fn show_held(&mut self) {
        if self.editor.unfinished().is_none()
            && let Some((update, text)) = self.held.take()
        {
            self.editor.set_text(text, update);
        }
    }

    pub fn is_composing(&self) -> bool {
        self.editor.marked().is_some()
    }

    /// The platform knows nothing about an unfinished syllable with no mark, so the next key or the next
    /// text ends it.
    fn finish_unmarked(&mut self) -> Finished {
        if self.is_composing() {
            Finished::Nothing
        } else {
            self.finish_composition()
        }
    }

    /// The text of the IME is finished now.
    fn finish_composition(&mut self) -> Finished {
        let finished = match (self.editor.unfinished(), self.is_composing()) {
            (None, _) => Finished::Nothing,
            (Some(_), false) => Finished::Unmarked,
            (Some(_), true) => Finished::Marked,
        };
        self.editor.unmark();
        self.show_held();
        finished
    }

    fn place_at(&self, position: Point<Pixels>) -> usize {
        self.drawn.as_ref().map_or(0, |(line, bounds)| {
            line.closest_index_for_x(position.x - bounds.left() + self.scroll)
        })
    }
}

/// The part of a running app that a text field needs.
pub(crate) trait FieldHost: Clone + 'static {
    /// `None` means that the node is gone.
    fn with_field<A>(&self, id: NodeId, body: impl FnOnce(&mut Field) -> A) -> Option<A>;

    fn text_changed(&self, id: NodeId, changed: Changed, cx: &mut App);

    /// If a text field has the focus and uses this key. Then no node gets the key.
    fn field_takes_key(&self, keystroke: &Keystroke, window: &Window, cx: &App) -> bool;
}

/// Runs a change of a person, shows it, and tells Scala about it.
fn change_field(
    host: &impl FieldHost,
    id: NodeId,
    window: &mut Window,
    cx: &mut App,
    change: impl FnOnce(&mut Editor),
) {
    let result = host.with_field(id, |field| (field.change(change), field.focus.clone()));
    let Some((changed, focus)) = result else {
        return;
    };
    window.refresh();
    if let Some(focus) = focus {
        window.notify_text_input_changed(&focus);
    }
    if let Some(changed) = changed {
        host.text_changed(id, changed, cx);
    }
}

// The keys

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Action {
    Move { to: Movement, extends: bool },
    Delete(Movement),
    SelectAll,
    Copy,
    Cut,
    Paste,
    Undo,
    Redo,
}

/// What a menu can do with a text field.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum FieldCommand {
    SelectAll,
    Copy,
    Cut,
    Paste,
    Undo,
    Redo,
}

/// Runs a command that a person selected in a menu. A selection with the mouse does not go to the field, so
/// the text of the IME must end first.
pub(crate) fn run_command(
    host: &impl FieldHost,
    id: NodeId,
    command: FieldCommand,
    window: &mut Window,
    cx: &mut App,
) {
    finish_composition(host, id, window, cx);
    let action = match command {
        FieldCommand::SelectAll => Action::SelectAll,
        FieldCommand::Copy => Action::Copy,
        FieldCommand::Cut => Action::Cut,
        FieldCommand::Paste => Action::Paste,
        FieldCommand::Undo => Action::Undo,
        FieldCommand::Redo => Action::Redo,
    };
    run_action(host, id, action, window, cx);
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum KeyUse {
    /// The platform gives the text to the [`InputHandler`] after the key.
    Text,
    Do(Action),
}

/// What a text field does with a key. `None` means that the app gets it, for example Enter.
fn use_of(keystroke: &Keystroke, is_mac: bool) -> Option<KeyUse> {
    let Keystroke { modifiers, key, .. } = keystroke;
    let extends = modifiers.shift;
    let (command, other) = if is_mac {
        (modifiers.platform, modifiers.control)
    } else {
        (modifiers.control, modifiers.platform)
    };
    // On Windows, Control and Alt together type a character on some keyboards.
    let types = !modifiers.platform && (!modifiers.control || modifiers.alt);
    let word = if is_mac { modifiers.alt } else { command };
    let line = is_mac && command;
    let action = match key.as_str() {
        "left" | "right" | "up" | "down" | "home" | "end" | "backspace" | "delete"
            if other || modifiers.function =>
        {
            return None;
        }
        "left" if line => go(Movement::Start, extends),
        "right" if line => go(Movement::End, extends),
        "left" if word => go(Movement::WordLeft, extends),
        "right" if word => go(Movement::WordRight, extends),
        "left" => go(Movement::Left, extends),
        "right" => go(Movement::Right, extends),
        // There is no other line.
        "up" | "home" => go(Movement::Start, extends),
        "down" | "end" => go(Movement::End, extends),
        "backspace" if line => Action::Delete(Movement::Start),
        "backspace" if word => Action::Delete(Movement::WordLeft),
        "backspace" => Action::Delete(Movement::Left),
        "delete" if line => Action::Delete(Movement::End),
        "delete" if word => Action::Delete(Movement::WordRight),
        "delete" => Action::Delete(Movement::Right),
        letter if command && !other && !modifiers.alt => match (letter, modifiers.shift) {
            ("a", false) => Action::SelectAll,
            ("c", false) => Action::Copy,
            ("x", false) => Action::Cut,
            ("v", false) => Action::Paste,
            ("z", false) => Action::Undo,
            ("z", true) => Action::Redo,
            ("y", false) if !is_mac => Action::Redo,
            _ => return None,
        },
        _ if types && types_text(keystroke) => return Some(KeyUse::Text),
        _ => return None,
    };
    Some(KeyUse::Do(action))
}

fn go(to: Movement, extends: bool) -> Action {
    Action::Move { to, extends }
}

fn types_text(keystroke: &Keystroke) -> bool {
    let has_text = keystroke
        .key_char
        .as_ref()
        .is_some_and(|text| !is_control(text));
    // In a browser, a key that starts an IME has a name such as `ㅎ` or `process`, and no text.
    let starts_ime = matches!(keystroke.key.as_str(), "process" | "unidentified" | "dead");
    has_text || starts_ime || keystroke.key.chars().count() == 1
}

/// Enter types a line break, and the app gets that key.
fn is_control(text: &str) -> bool {
    !text.is_empty() && text.chars().all(char::is_control)
}

impl Field {
    pub fn takes_key(&self, keystroke: &Keystroke, is_mac: bool) -> bool {
        self.is_composing() || use_of(keystroke, is_mac).is_some()
    }
}

/// Finishes a Korean syllable that has no mark. The platform does not do it, because it knows nothing
/// about the syllable.
pub(crate) fn finish_syllable(host: &impl FieldHost, id: NodeId, window: &mut Window) {
    if host.with_field(id, Field::finish_unmarked) == Some(Finished::Unmarked) {
        window.refresh();
    }
}

/// Handles a key that went down. The platform gets the key when the result is `false`.
pub(crate) fn press_key(
    host: &impl FieldHost,
    id: NodeId,
    keystroke: &Keystroke,
    window: &mut Window,
    cx: &mut App,
) -> bool {
    // The IME gets its keys from the platform.
    finish_syllable(host, id, window);
    let is_composing = host.with_field(id, |field| field.is_composing());
    let action = match use_of(keystroke, cx.platform_info().is_mac()) {
        Some(KeyUse::Do(action)) if is_composing == Some(false) => action,
        Some(KeyUse::Do(_) | KeyUse::Text) | None => return false,
    };
    run_action(host, id, action, window, cx)
}

/// `false` means that the platform must do it.
fn run_action(
    host: &impl FieldHost,
    id: NodeId,
    action: Action,
    window: &mut Window,
    cx: &mut App,
) -> bool {
    let mut change = |change: &dyn Fn(&mut Editor)| {
        change_field(host, id, window, cx, change);
        true
    };
    match action {
        Action::Move { to, extends } => change(&|editor| editor.move_cursor(to, extends)),
        Action::Delete(to) => change(&|editor| editor.delete(to)),
        Action::SelectAll => change(&Editor::select_all),
        Action::Undo => change(&Editor::undo),
        Action::Redo => change(&Editor::redo),
        Action::Copy => copy(host, id, cx),
        Action::Cut => {
            let is_copied = copy(host, id, cx);
            if is_copied {
                change_field(host, id, window, cx, |editor| {
                    if !editor.selection().is_empty() {
                        editor.insert_as_step("");
                    }
                });
            }
            is_copied
        }
        // In a browser, GPUI has no text here. The browser then sends a paste event for the key.
        Action::Paste => match cx.read_from_clipboard() {
            Some(item) => {
                paste(host, id, &item, window, cx);
                true
            }
            None => false,
        },
    }
}

/// `false` means that the platform has no clipboard. Then the browser copies by itself, because GPUI
/// keeps the text and the selection in an invisible field of the page.
fn copy(host: &impl FieldHost, id: NodeId, cx: &mut App) -> bool {
    let text = host.with_field(id, |field| field.editor.selected_text().to_owned());
    crate::clipboard_is_available() && {
        if let Some(text) = text.filter(|text| !text.is_empty()) {
            cx.write_to_clipboard(ClipboardItem::new_string(text));
        }
        true
    }
}

fn paste(
    host: &impl FieldHost,
    id: NodeId,
    item: &ClipboardItem,
    window: &mut Window,
    cx: &mut App,
) {
    if let Some(text) = item.text() {
        let text = one_line(&text);
        if !text.is_empty() {
            change_field(host, id, window, cx, |editor| editor.insert_as_step(&text));
        }
    }
}

/// A line break or a tab becomes a space.
fn one_line(text: &str) -> String {
    text.replace("\r\n", " ")
        .chars()
        .map(|character| match character {
            '\n' | '\r' | '\t' | '\u{b}' | '\u{c}' | '\u{85}' | '\u{2028}' | '\u{2029}' => ' ',
            other => other,
        })
        .filter(|character| !character.is_control())
        .collect()
}

// The mouse

pub(crate) fn press_mouse(
    host: &impl FieldHost,
    id: NodeId,
    down: &MouseDownEvent,
    window: &mut Window,
    cx: &mut App,
) {
    window.request_virtual_keyboard();
    let place = host.with_field(id, |field| {
        field.is_selecting = true;
        field.place_at(down.position)
    });
    let Some(place) = place else { return };
    change_field(host, id, window, cx, |editor| match down.click_count {
        0 | 1 => editor.move_to(place, down.modifiers.shift),
        2 => editor.select_word(place),
        _ => editor.select_all(),
    });
}

/// The person can move the mouse out of the field while the button is down.
fn follow_mouse(host: &impl FieldHost, id: NodeId, window: &mut Window) {
    window.on_mouse_event({
        let host = host.clone();
        move |moved: &MouseMoveEvent, phase, window, cx| {
            if phase == DispatchPhase::Capture && moved.pressed_button == Some(MouseButton::Left) {
                let place = host.with_field(id, |field| {
                    field.is_selecting.then(|| field.place_at(moved.position))
                });
                if let Some(Some(place)) = place {
                    change_field(&host, id, window, cx, |editor| editor.move_to(place, true));
                }
            }
        }
    });
    window.on_mouse_event({
        let host = host.clone();
        move |_: &MouseUpEvent, phase, _window, _cx| {
            if phase == DispatchPhase::Capture {
                host.with_field(id, |field| field.is_selecting = false);
            }
        }
    });
    window.on_mouse_event({
        let host = host.clone();
        move |_: &MouseDownEvent, phase, window, cx| {
            // A click ends the text of the IME, before the click does something.
            if phase == DispatchPhase::Capture {
                finish_composition(&host, id, window, cx);
            }
        }
    });
}

pub(crate) fn finish_composition(
    host: &impl FieldHost,
    id: NodeId,
    window: &mut Window,
    cx: &mut App,
) {
    match host.with_field(id, Field::finish_composition) {
        Some(Finished::Nothing) | None => {}
        // The line below the text goes away, and the text of the model can show.
        Some(Finished::Unmarked) => window.refresh(),
        Some(Finished::Marked) => {
            window.refresh();
            crate::end_platform_composition(cx);
        }
    }
}

// The IME

/// What the platform uses to type into the field. It is there while the field has the focus.
pub(crate) struct FieldInput<H> {
    pub host: H,
    pub id: NodeId,
}

impl<H: FieldHost> InputHandler for FieldInput<H> {
    fn selected_text_range(
        &mut self,
        _ignore_disabled_input: bool,
        _window: &mut Window,
        _cx: &mut App,
    ) -> Option<UTF16Selection> {
        self.host.with_field(self.id, |field| {
            let selection = field.editor.selection();
            UTF16Selection {
                range: field.editor.range_to_utf16(&selection.range()),
                reversed: selection.head < selection.anchor,
            }
        })
    }

    fn marked_text_range(&mut self, _window: &mut Window, _cx: &mut App) -> Option<Range<usize>> {
        self.host
            .with_field(self.id, |field| {
                let marked = field.editor.marked()?;
                Some(field.editor.range_to_utf16(&marked))
            })
            .flatten()
    }

    fn text_for_range(
        &mut self,
        range_utf16: Range<usize>,
        adjusted_range: &mut Option<Range<usize>>,
        _window: &mut Window,
        _cx: &mut App,
    ) -> Option<String> {
        self.host.with_field(self.id, |field| {
            let range = field.editor.range_from_utf16(&range_utf16);
            *adjusted_range = Some(field.editor.range_to_utf16(&range));
            field.editor.text()[range].to_owned()
        })
    }

    fn replace_text_in_range(
        &mut self,
        replacement_range: Option<Range<usize>>,
        text: &str,
        window: &mut Window,
        cx: &mut App,
    ) {
        if !is_control(text) {
            let text = one_line(text);
            if replacement_range.is_none() {
                self.host.with_field(self.id, Field::finish_unmarked);
            }
            change_field(&self.host, self.id, window, cx, |editor| {
                if crate::types_korean_with_no_mark() {
                    editor.insert_letter(replacement_range.as_ref(), &text);
                } else {
                    editor.insert(replacement_range.as_ref(), &text);
                }
            });
        }
    }

    fn replace_and_mark_text_in_range(
        &mut self,
        range_utf16: Option<Range<usize>>,
        new_text: &str,
        new_selected_range: Option<Range<usize>>,
        window: &mut Window,
        cx: &mut App,
    ) {
        let text = one_line(new_text);
        if range_utf16.is_none() {
            self.host.with_field(self.id, Field::finish_unmarked);
        }
        change_field(&self.host, self.id, window, cx, |editor| {
            editor.mark(range_utf16.as_ref(), &text, new_selected_range.as_ref());
        });
    }

    fn unmark_text(&mut self, window: &mut Window, cx: &mut App) {
        change_field(&self.host, self.id, window, cx, Editor::unmark);
    }

    fn paste(&mut self, item: ClipboardItem, window: &mut Window, cx: &mut App) {
        paste(&self.host, self.id, &item, window, cx);
    }

    /// The window of the IME opens next to it.
    fn bounds_for_range(
        &mut self,
        range_utf16: Range<usize>,
        _window: &mut Window,
        _cx: &mut App,
    ) -> Option<Bounds<Pixels>> {
        self.host
            .with_field(self.id, |field| {
                let (line, bounds) = field.drawn.as_ref()?;
                let range = field.editor.range_from_utf16(&range_utf16);
                Some(part_of_line(line, *bounds, field.scroll, &range))
            })
            .flatten()
    }

    fn selection_bounds_for_range(
        &mut self,
        range_utf16: Range<usize>,
        window: &mut Window,
        cx: &mut App,
    ) -> Vec<Bounds<Pixels>> {
        self.bounds_for_range(range_utf16, window, cx)
            .into_iter()
            .collect()
    }

    fn character_index_for_point(
        &mut self,
        point: Point<Pixels>,
        _window: &mut Window,
        _cx: &mut App,
    ) -> Option<usize> {
        self.host.with_field(self.id, |field| {
            let place = field.place_at(point).min(field.editor.text().len());
            field.editor.range_to_utf16(&(0..place)).end
        })
    }

    fn set_selected_text_range(
        &mut self,
        range_utf16: Range<usize>,
        window: &mut Window,
        cx: &mut App,
    ) {
        change_field(&self.host, self.id, window, cx, |editor| {
            editor.select_utf16(&range_utf16);
        });
    }

    fn element_bounds(&mut self, _window: &mut Window, _cx: &mut App) -> Option<Bounds<Pixels>> {
        self.host
            .with_field(self.id, |field| {
                field.drawn.as_ref().map(|(_, bounds)| *bounds)
            })
            .flatten()
    }

    fn text_length_utf16(&mut self, _window: &mut Window, _cx: &mut App) -> Option<usize> {
        self.host
            .with_field(self.id, |field| field.editor.text().encode_utf16().count())
    }

    /// macOS then gives a key to the IME before the app, when the person uses one.
    fn prefers_ime_for_printable_keys(&mut self, _window: &mut Window, _cx: &mut App) -> bool {
        true
    }
}

// The line

/// The text of a field, with the cursor, the selection and a line below the text of the IME. It fills
/// the width of the field.
pub(crate) struct FieldLine<H> {
    pub host: H,
    pub id: NodeId,
    pub placeholder: SharedString,
}

pub(crate) struct LineLayout {
    line: ShapedLine,
    /// The text can be the placeholder, and then the cursor is at its start.
    cursor: Bounds<Pixels>,
    selection: Bounds<Pixels>,
    scroll: Pixels,
    focus: Option<FocusHandle>,
}

fn part_of_line(
    line: &ShapedLine,
    bounds: Bounds<Pixels>,
    scroll: Pixels,
    range: &Range<usize>,
) -> Bounds<Pixels> {
    let x = |at| bounds.left() - scroll + line.x_for_index(at);
    Bounds::from_corners(
        point(x(range.start), bounds.top()),
        point(x(range.end), bounds.bottom()),
    )
}

/// How far the line moves to the left, so that the cursor is in the view, with the shortest way.
fn scroll_to(cursor: Pixels, line_width: Pixels, view: Pixels, scroll: Pixels) -> Pixels {
    let end = cursor + CURSOR_WIDTH;
    let longest = (line_width + CURSOR_WIDTH - view).max(px(0.0));
    scroll.max(end - view).min(cursor).min(longest).max(px(0.0))
}

impl<H: FieldHost> Element for FieldLine<H> {
    type RequestLayoutState = ();
    type PrepaintState = Option<LineLayout>;

    fn id(&self) -> Option<ElementId> {
        None
    }

    fn source_location(&self) -> Option<&'static std::panic::Location<'static>> {
        None
    }

    fn request_layout(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        window: &mut Window,
        cx: &mut App,
    ) -> (LayoutId, ()) {
        let mut style = Style::default();
        style.size.width = relative(1.0).into();
        style.size.height = window.line_height().into();
        (window.request_layout(style, [], cx), ())
    }

    fn prepaint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        bounds: Bounds<Pixels>,
        _layout: &mut (),
        window: &mut Window,
        cx: &mut App,
    ) -> Option<LineLayout> {
        let is_focused = self.host.with_field(self.id, |field| {
            let focus = field.focus.as_ref();
            let is_focused = focus.is_some_and(|focus| focus.is_focused(window));
            field.is_used |= is_focused;
            is_focused
        })?;
        if !is_focused {
            // The focus can go away while the IME is not done.
            finish_composition(&self.host, self.id, window, cx);
        }
        self.host.with_field(self.id, |field| {
            let line = shape(field.editor(), &self.placeholder, window);
            let is_empty = field.editor.text().is_empty();
            let selection = field.editor.selection();
            let cursor = line.x_for_index(selection.head);
            let width = if is_empty { px(0.0) } else { line.width() };
            field.scroll = if is_focused {
                scroll_to(cursor, width, bounds.size.width, field.scroll)
            } else {
                px(0.0)
            };
            let cursor = Bounds::new(
                point(bounds.left() - field.scroll + cursor, bounds.top()),
                size(CURSOR_WIDTH, bounds.size.height),
            );
            field.drawn = Some((line.clone(), bounds));
            LineLayout {
                selection: part_of_line(&line, bounds, field.scroll, &selection.range()),
                line,
                cursor,
                scroll: field.scroll,
                focus: field.focus.clone().filter(|_| is_focused),
            }
        })
    }

    fn paint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        bounds: Bounds<Pixels>,
        _layout: &mut (),
        prepaint: &mut Option<LineLayout>,
        window: &mut Window,
        cx: &mut App,
    ) {
        let Some(layout) = prepaint.take() else {
            return;
        };
        let color = window.text_style().color;
        window.with_content_mask(Some(ContentMask { bounds }), |window| {
            let has_selection = !layout.selection.is_empty();
            if layout.focus.is_some() && has_selection {
                window.paint_quad(fill(layout.selection, rgba(SELECTION_COLOR)));
            }
            let origin = point(bounds.left() - layout.scroll, bounds.top());
            let height = window.line_height();
            let painted = layout
                .line
                .paint(origin, height, TextAlign::Left, None, window, cx);
            if let Err(error) = painted {
                crate::warn(&format!("GPUI cannot paint a text field: {error:#}"));
            }
            if layout.focus.is_some() && !has_selection && window.is_window_active() {
                window.paint_quad(fill(layout.cursor, color));
            }
        });
        if let Some(focus) = layout.focus {
            let input = FieldInput {
                host: self.host.clone(),
                id: self.id,
            };
            window.handle_input(&focus, input, cx);
        }
        follow_mouse(&self.host, self.id, window);
    }
}

/// The model can have a line break, and GPUI draws one line only. A space has the same number of bytes,
/// so all places stay correct.
pub(crate) fn drawn_text(editor: &Editor) -> String {
    editor.text().replace(['\n', '\r'], " ")
}

fn shape(editor: &Editor, placeholder: &SharedString, window: &Window) -> ShapedLine {
    let style = window.text_style();
    let run = |len, color, underline| TextRun {
        len,
        font: style.font(),
        color,
        background_color: None,
        underline,
        strikethrough: None,
    };
    let text = drawn_text(editor);
    let (text, runs) = if text.is_empty() {
        let text = placeholder.replace(['\n', '\r'], " ");
        let color = style.color.opacity(PLACEHOLDER_OPACITY);
        let runs = vec![run(text.len(), color, None)];
        (text, runs)
    } else {
        let marked = editor.unfinished().unwrap_or(0..0);
        let underline = UnderlineStyle {
            thickness: px(1.0),
            color: Some(style.color),
            wavy: false,
        };
        let runs = [
            run(marked.start, style.color, None),
            run(marked.len(), style.color, Some(underline)),
            run(text.len() - marked.end, style.color, None),
        ];
        let runs = runs.into_iter().filter(|run| run.len > 0).collect();
        (text, runs)
    };
    let font_size = style.font_size.to_pixels(window.rem_size());
    window
        .text_system()
        .shape_line(text.into(), font_size, &runs, None)
}

#[cfg(test)]
#[path = "text_field_tests.rs"]
mod tests;
