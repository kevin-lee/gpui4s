//! Runs an app in GPUI test windows, with no display.

use std::cell::Cell;
use std::path::PathBuf;
use std::rc::Rc;
use std::sync::Arc;
use std::time::{Duration, Instant};

use gpui::{
    Action, App, ClipboardItem, ExternalPaths, FileDropEvent, InputHandler, KeyDownEvent,
    KeyUpEvent, Keystroke, Modifiers, MouseButton, OperatingSystem, OwnedMenu, OwnedMenuItem,
    PathPromptOptions, Pixels, PlatformInput, Point, ScrollDelta, ScrollEvent, TestAppContext,
    TestDispatcher, VisualTestContext, point, px,
};

use crate::app::Shim;
use crate::element::debug_selector;
use crate::images::{ImageLoader, ImageRequest};
use crate::protocol::{ImageId, ImageSource, NodeId, WindowId};
use crate::wake::WakeSignal;

/// An app in the test platform of GPUI. Call [`TestApp::end`] at the end of a test.
///
/// One thread must use it, because the test scheduler of GPUI belongs to the thread that creates
/// it. It does not have to be the main thread of the process.
pub struct TestApp {
    cx: TestAppContext,
    shim: Rc<Shim>,
    dispatcher: TestDispatcher,
    wake_signal: Arc<WakeSignal>,
    /// The window for the functions that do not name a node. `None` is the first one.
    selected: Cell<Option<WindowId>>,
}

impl TestApp {
    /// Launches the app and waits until its windows are open.
    pub fn launch(shim: &Rc<Shim>) -> Self {
        let dispatcher = TestDispatcher::new(0);
        let cx = TestAppContext::build(dispatcher.clone(), None);
        // Without it, the test scheduler reports a wake from another thread as an error.
        cx.background_executor.allow_parking();
        // `Application::run` calls the launch function in this way. `TestAppContext::update` would
        // also run the deferred functions after it, and the real platform does not.
        shim.launch(&mut cx.app.borrow_mut());
        cx.run_until_parked();
        let app = Self {
            cx,
            shim: shim.clone(),
            dispatcher,
            wake_signal: shim.wake_signal().clone(),
            selected: Cell::new(None),
        };
        app.activate();
        app
    }

    /// Makes the first window active, as macOS does for a new app. The test platform does not do it.
    /// GPUI tells nobody about the focus in a window that is not active.
    pub fn activate(&self) {
        if let Some(mut window) = self.window() {
            window.update(|window, _cx| window.activate_window());
        }
        self.cx.run_until_parked();
    }

    /// Runs the app until `done` gives `true`, and waits for wakes of other threads in that time.
    /// `false` means that it did not happen before the timeout.
    pub fn run_until(&self, done: impl Fn() -> bool, timeout: Duration) -> bool {
        let deadline = Instant::now() + timeout;
        loop {
            self.cx.run_until_parked();
            let rest = deadline.saturating_duration_since(Instant::now());
            if done() {
                return true;
            } else if rest.is_zero() {
                return false;
            }
            // A wake puts a task into the test scheduler, and that unparks this thread.
            std::thread::park_timeout(rest);
        }
    }

    /// Clicks the center of a node. `false` means that no window shows the node.
    pub fn click(&mut self, node: NodeId, modifiers: Modifiers) -> bool {
        let clicked = self.window().is_some_and(|mut window| {
            let bounds = window.debug_bounds(selector(node));
            if let Some(bounds) = bounds {
                window.simulate_click(bounds.center(), modifiers);
            }
            bounds.is_some()
        });
        self.cx.run_until_parked();
        clicked
    }

    /// Presses the left mouse button at the center of a node, and does not release it. `false` means
    /// that no window shows the node.
    pub fn press(&mut self, node: NodeId) -> bool {
        self.at_center(node, |window, center| {
            window.simulate_mouse_down(center, MouseButton::Left, Modifiers::none());
        })
    }

    /// Releases the left mouse button at the center of a node.
    pub fn release(&mut self, node: NodeId) -> bool {
        self.at_center(node, |window, center| {
            window.simulate_mouse_up(center, MouseButton::Left, Modifiers::none());
        })
    }

    /// Moves the mouse to a place in the first window, with no button down.
    pub fn move_to(&self, x: f32, y: f32) {
        self.move_with(x, y, None);
    }

    pub fn move_with(&self, x: f32, y: f32, pressed: Option<MouseButton>) {
        if let Some(mut window) = self.window() {
            window.simulate_mouse_move(point(px(x), px(y)), pressed, Modifiers::none());
        }
        self.cx.run_until_parked();
    }

    pub fn button_down(&self, x: f32, y: f32, button: MouseButton) {
        if let Some(mut window) = self.window() {
            window.simulate_mouse_down(point(px(x), px(y)), button, Modifiers::none());
        }
        self.cx.run_until_parked();
    }

    pub fn button_up(&self, x: f32, y: f32, button: MouseButton) {
        if let Some(mut window) = self.window() {
            window.simulate_mouse_up(point(px(x), px(y)), button, Modifiers::none());
        }
        self.cx.run_until_parked();
    }

    /// Moves the mouse to the center of a node. `false` means that no window shows the node.
    pub fn move_over(&mut self, node: NodeId) -> bool {
        self.at_center(node, |window, center| {
            window.simulate_mouse_move(center, None, Modifiers::none());
        })
    }

    /// Scrolls with the mouse over the center of a node. A negative `y` shows what is below.
    pub fn scroll(&mut self, node: NodeId, delta: ScrollDelta) -> bool {
        self.at_center(node, |window, position| {
            window.simulate_event(ScrollEvent {
                position,
                delta,
                ..Default::default()
            });
        })
    }

    /// Presses and releases a key, for example `a`, `shift-tab` or `enter`.
    pub fn key(&self, stroke: &str) {
        self.key_down(stroke, false);
        self.key_up(stroke);
    }

    /// Presses a key. `is_held` means that the keyboard repeats it.
    pub fn key_down(&self, stroke: &str, is_held: bool) {
        let keystroke = parsed(stroke);
        if let Some(mut window) = self.window() {
            window.simulate_event(KeyDownEvent {
                keystroke,
                is_held,
                prefer_character_input: false,
            });
        }
        self.cx.run_until_parked();
    }

    pub fn key_up(&self, stroke: &str) {
        let keystroke = parsed(stroke);
        if let Some(mut window) = self.window() {
            window.simulate_event(KeyUpEvent { keystroke });
        }
        self.cx.run_until_parked();
    }

    /// Types a text into the field with the focus, one character after the other. The platform first
    /// gives each key to the app, and then the text to the field.
    pub fn type_text(&self, text: &str) {
        for character in text.chars() {
            let key = match character {
                ' ' => "space".to_owned(),
                '\n' => "enter".to_owned(),
                other => other.to_lowercase().to_string(),
            };
            let keystroke = Keystroke {
                modifiers: Modifiers::none(),
                key,
                key_char: Some(character.to_string()),
            };
            if let Some(mut window) = self.window() {
                window.update(|window, cx| window.dispatch_keystroke(keystroke, cx));
            }
        }
        self.cx.run_until_parked();
    }

    /// Does what the Input Method Editor (IME) of the platform does while its text is not finished.
    /// `false` means that no field has the focus.
    pub fn compose(&self, text: &str) -> bool {
        self.with_input(|input, window, cx| {
            input.replace_and_mark_text_in_range(None, text, None, window, cx);
        })
    }

    /// The IME finishes its text.
    pub fn commit(&self, text: &str) -> bool {
        self.with_input(|input, window, cx| {
            input.replace_text_in_range(None, text, window, cx);
        })
    }

    /// What macOS does for Korean text: it puts each version of a syllable in the place of the one before
    /// it, and does not say that the syllable is not finished. The range counts UTF-16 units.
    pub fn insert_text(&self, text: &str, range: Option<std::ops::Range<usize>>) -> bool {
        self.with_input(|input, window, cx| {
            input.replace_text_in_range(range, text, window, cx);
        })
    }

    pub(crate) fn with_input(
        &self,
        act: impl FnOnce(&mut dyn InputHandler, &mut gpui::Window, &mut App),
    ) -> bool {
        let found = self.window().is_some_and(|mut window| {
            window.update(|window, cx| match self.shim.focused_input(window, cx) {
                Some(mut input) => {
                    act(&mut input, window, cx);
                    true
                }
                None => false,
            })
        });
        self.cx.run_until_parked();
        found
    }

    /// Runs the tasks that wait.
    pub fn run_until_parked(&self) {
        self.cx.run_until_parked();
    }

    /// Drags files from another app to a place in the first window.
    pub fn drag_files(&self, x: f32, y: f32, files: &[PathBuf]) {
        self.file_drop(FileDropEvent::Entered {
            position: point(px(x), px(y)),
            paths: ExternalPaths(files.iter().cloned().collect()),
        });
    }

    pub fn move_files(&self, x: f32, y: f32) {
        self.file_drop(FileDropEvent::Pending {
            position: point(px(x), px(y)),
        });
    }

    /// Drops the files, with the events of macOS.
    pub fn drop_files(&self, x: f32, y: f32) {
        self.file_drop(FileDropEvent::Submit {
            position: point(px(x), px(y)),
        });
        self.file_drop(FileDropEvent::Exited);
    }

    /// The person moves the files out of the window.
    pub fn leave_with_files(&self) {
        self.file_drop(FileDropEvent::Exited);
    }

    fn file_drop(&self, event: FileDropEvent) {
        if let Some(mut window) = self.window() {
            window.update(|window, cx| window.dispatch_event(PlatformInput::FileDrop(event), cx));
        }
        self.cx.run_until_parked();
    }

    /// If a dialog that opens files or folders waits for an answer.
    pub fn has_open_dialog(&self) -> bool {
        self.cx.did_prompt_for_paths()
    }

    /// If a dialog for the place of a new file waits for an answer.
    pub fn has_save_dialog(&self) -> bool {
        self.cx.did_prompt_for_new_path()
    }

    /// Selects the paths in the oldest dialog that opens files or folders. `None` cancels it. It gives the
    /// options of the dialog, or `None` when no dialog is open.
    pub fn choose_paths(&self, paths: Option<Vec<PathBuf>>) -> Option<PathPromptOptions> {
        let mut found = None;
        if self.has_open_dialog() {
            self.cx.simulate_path_prompt_response(|options| {
                found = Some(options.clone());
                paths
            });
            self.cx.run_until_parked();
        }
        found
    }

    /// Selects the place in the oldest dialog for a new file. `None` cancels it. It gives the folder where
    /// the dialog started, or `None` when no dialog is open.
    pub fn choose_new_path(&self, path: Option<PathBuf>) -> Option<PathBuf> {
        let mut found = None;
        if self.has_save_dialog() {
            self.cx.simulate_new_path_selection(|folder| {
                found = Some(folder.to_path_buf());
                path
            });
            self.cx.run_until_parked();
        }
        found
    }

    /// The menus of the platform as lines, for example `File > Save [cmd-s]`. A gray item has `(gray)` at the
    /// end, and an item with a check mark has `(checked)`.
    pub fn menu_lines(&self) -> Vec<String> {
        (self.menu_items().into_iter())
            .map(|item| {
                let keys = (item.keys).map_or(String::new(), |keys| format!(" [{keys}]"));
                let gray = if item.is_gray { " (gray)" } else { "" };
                let checked = if item.is_checked { " (checked)" } else { "" };
                format!("{}{keys}{gray}{checked}", item.path)
            })
            .collect()
    }

    /// Clicks a menu item with the mouse, for example `File > Save`. `false` means that the item is gray, or
    /// that there is none.
    pub fn click_menu(&self, path: &str) -> bool {
        let item = (self.menu_items().into_iter()).find(|item| item.path == path && !item.is_gray);
        let is_found = item.is_some();
        if let Some(item) = item {
            self.cx
                .update(|cx| cx.dispatch_action(item.action.as_ref()));
        }
        self.cx.run_until_parked();
        is_found
    }

    /// Presses a key as macOS does for a key with Command: the window gets it first, and the menus get it when
    /// the window did not use it. It gives the menu item that had the key.
    pub fn key_with_menus(&self, stroke: &str) -> Option<String> {
        let keystroke = parsed(stroke);
        let down = PlatformInput::KeyDown(KeyDownEvent {
            keystroke: keystroke.clone(),
            is_held: false,
            prefer_character_input: false,
        });
        let propagates = (self.window()).is_none_or(|mut window| {
            window.update(|window, cx| window.dispatch_event(down, cx).propagate)
        });
        // AppKit calls the menu before the app handles its next task.
        let item = (self.menu_items().into_iter())
            .filter(|_| propagates)
            .find(|item| {
                !item.is_gray
                    && item
                        .keys
                        .as_ref()
                        .is_some_and(|keys| parsed(keys) == keystroke)
            });
        if let Some(item) = &item {
            self.cx
                .update(|cx| cx.dispatch_action(item.action.as_ref()));
        }
        self.cx.run_until_parked();
        self.key_up(stroke);
        item.map(|item| item.path)
    }

    fn menu_items(&self) -> Vec<TestMenuItem> {
        self.cx.update(|cx| {
            let mut items = Vec::new();
            for menu in cx.get_menus().unwrap_or_default() {
                collect_items(&menu, menu.name.as_ref(), cx, &mut items);
            }
            items
        })
    }

    /// The text in the clipboard of the test platform.
    pub fn clipboard(&self) -> Option<String> {
        self.cx.read_from_clipboard()?.text()
    }

    pub fn set_clipboard(&self, text: &str) {
        self.cx
            .write_to_clipboard(ClipboardItem::new_string(text.to_owned()));
    }

    /// Moves the clock of the app forward. GPUI then runs the timers that are due.
    pub fn advance(&self, time: Duration) {
        self.cx.background_executor.advance_clock(time);
        self.cx.run_until_parked();
    }

    /// Does what GPUI does directly before it draws a frame. The test platform has no frames.
    /// `false` means that nothing waited for a frame.
    pub fn next_frame(&self) -> bool {
        let waited = self.window().is_some_and(|mut window| {
            window.update(|window, cx| window.simulate_next_frame(cx) > 0)
        });
        self.cx.run_until_parked();
        waited
    }

    fn at_center(
        &mut self,
        node: NodeId,
        act: impl FnOnce(&mut VisualTestContext, Point<Pixels>),
    ) -> bool {
        let found = self.window().is_some_and(|mut window| {
            let bounds = window.debug_bounds(selector(node));
            if let Some(bounds) = bounds {
                act(&mut window, bounds.center());
            }
            bounds.is_some()
        });
        self.cx.run_until_parked();
        found
    }

    /// Answers each address of an image. `None` gives the status 404, as the test app does without
    /// this function.
    pub fn serve(&self, content: fn(&str) -> Option<Vec<u8>>) {
        use gpui::http_client::{AsyncBody, FakeHttpClient, Response};

        let client = FakeHttpClient::create(move |request| async move {
            let (status, body) = match content(&request.uri().to_string()) {
                Some(body) => (200, AsyncBody::from(body)),
                None => (404, AsyncBody::empty()),
            };
            Ok(Response::builder().status(status).body(body)?)
        });
        self.update(|cx| cx.set_http_client(client));
    }

    /// If GPUI has the decoded pixels of an image, or loads it, or knows that it is broken.
    pub fn has_image(&self, id: ImageId) -> bool {
        // The ID alone names the image.
        let source = ImageSource::Uri { uri: "".into() };
        self.cx
            .read(|cx| cx.has_asset::<ImageLoader>(&ImageRequest { id, source }))
    }

    /// Runs a function with the GPUI context, and draws what it changed.
    pub fn update(&self, change: impl FnOnce(&mut App)) {
        self.cx.update(change);
        self.cx.run_until_parked();
    }

    /// Where the window shows the node, as `(x, y, width, height)` in pixels.
    pub fn bounds(&self, node: NodeId) -> Option<(f32, f32, f32, f32)> {
        let bounds = self.window()?.debug_bounds(selector(node))?;
        Some((
            bounds.origin.x.into(),
            bounds.origin.y.into(),
            bounds.size.width.into(),
            bounds.size.height.into(),
        ))
    }

    /// The rectangles that GPUI painted in the first window, as `(x, y, width, height)` in pixels and with
    /// their background. The part outside of their container is cut off.
    #[cfg(test)]
    pub fn painted_boxes(&self) -> Vec<((f32, f32, f32, f32), gpui::Hsla)> {
        let Some(mut window) = self.window() else {
            return Vec::new();
        };
        window.update(|window, _cx| {
            let scale = window.scale_factor();
            (window.painted_quads().into_iter())
                .filter_map(|quad| {
                    let color = quad.background.as_solid()?;
                    let bounds = quad.bounds.intersect(&quad.content_mask.bounds);
                    let pixels = |value: gpui::ScaledPixels| value.as_f32() / scale;
                    let place = (
                        pixels(bounds.origin.x),
                        pixels(bounds.origin.y),
                        pixels(bounds.size.width),
                        pixels(bounds.size.height),
                    );
                    Some((place, color))
                })
                .collect()
        })
    }

    /// Clicks the close button of the first window, as a person does. `false` means that the window
    /// stays open, or that no window is open.
    pub fn close_window(&self) -> bool {
        let closed = self.window().is_some_and(|mut window| {
            // It asks the app, and it does not close the window.
            window.simulate_close() && {
                window.update(|window, _cx| window.remove_window());
                true
            }
        });
        self.cx.run_until_parked();
        closed
    }

    /// Draws each question in the window, as GPUI does in a browser. [`TestApp::question`] and
    /// [`TestApp::answer`] do not find such a question.
    pub fn draw_questions_in_the_window(&self) {
        self.update(|cx| cx.set_prompt_builder(crate::question::draw_question));
    }

    /// If the first window shows a question that GPUI drew.
    pub fn draws_a_question(&self) -> bool {
        self.window()
            .is_some_and(|mut window| window.update(|window, _cx| window.has_active_prompt()))
    }

    /// Clicks a place in the first window, in pixels.
    pub fn click_at(&self, x: f32, y: f32) {
        if let Some(mut window) = self.window() {
            window.simulate_click(gpui::point(gpui::px(x), gpui::px(y)), Modifiers::none());
        }
        self.cx.run_until_parked();
    }

    /// Presses and releases the left mouse button, as the last one of `count` fast clicks.
    pub fn press_times(&self, x: f32, y: f32, count: usize) {
        if let Some(mut window) = self.window() {
            window.simulate_event(gpui::MouseDownEvent {
                position: point(px(x), px(y)),
                click_count: count,
                ..Default::default()
            });
        }
        self.button_up(x, y, MouseButton::Left);
    }

    /// The message and the detail of the question that waits for an answer.
    pub fn question(&self) -> Option<(String, String)> {
        self.cx.pending_prompt()
    }

    /// Selects the button with this label in the question. `false` means that no question is open.
    pub fn answer(&self, label: &str) -> bool {
        let is_open = self.cx.has_pending_prompt();
        if is_open {
            self.cx.simulate_prompt_answer(label);
            self.cx.run_until_parked();
        }
        is_open
    }

    /// Ends the app as GPUI does before the process ends, for example for a quit from the Dock.
    pub fn quit(&self) {
        self.cx.update(|cx| cx.shutdown());
        self.cx.run_until_parked();
    }

    /// Makes another app active, as a person does with a click on it.
    pub fn deactivate(&self) {
        if let Some(mut window) = self.window() {
            window.deactivate_window();
        }
    }

    /// If the first window has the focus of the keyboard.
    pub fn is_active(&self) -> bool {
        self.window()
            .is_some_and(|mut window| window.update(|window, _cx| window.is_window_active()))
    }

    pub fn window_count(&self) -> usize {
        self.cx.windows().len()
    }

    /// The title of the first window.
    pub fn title(&self) -> Option<String> {
        self.window()?.window_title()
    }

    /// The same steps that the `gpui::test` macro runs at the end of a test.
    pub fn end(self) {
        let Self {
            cx,
            shim: _,
            dispatcher,
            wake_signal,
            selected: _,
        } = self;
        wake_signal.end();
        let scheduler = dispatcher.scheduler().clone();
        cx.run_until_parked();
        cx.update(|cx| {
            cx.background_executor().forbid_parking();
            cx.quit();
        });
        cx.run_until_parked();
        cx.quit();
        drop(cx);
        dispatcher.drain_tasks();
        scheduler.end_test();
    }

    /// All later functions are for this window, and it becomes the active one, as after a click into it.
    pub fn select(&self, window: WindowId) {
        self.selected.set(Some(window));
        self.activate();
    }

    /// The window that the functions are for.
    pub fn selected(&self) -> Option<WindowId> {
        self.selected.get()
    }

    /// The place and the size of the selected window on the screen, as `(x, y, width, height)`.
    pub fn place(&self) -> Option<(f32, f32, f32, f32)> {
        let bounds = self.window()?.update(|window, _cx| window.bounds());
        Some((
            bounds.origin.x.into(),
            bounds.origin.y.into(),
            bounds.size.width.into(),
            bounds.size.height.into(),
        ))
    }

    fn window(&self) -> Option<VisualTestContext> {
        let window = match self.selected.get() {
            Some(id) => self.shim.window_handle(id)?,
            None => *self.cx.windows().first()?,
        };
        Some(VisualTestContext::from_window(window, &self.cx))
    }
}

struct TestMenuItem {
    path: String,
    action: Box<dyn Action>,
    keys: Option<String>,
    is_gray: bool,
    is_checked: bool,
}

/// Follows the rules of GPUI for the menus of macOS: the first key binding of an action gives the keys, and
/// an item is gray when nothing listens to the type of its action.
fn collect_items(menu: &OwnedMenu, path: &str, cx: &mut App, items: &mut Vec<TestMenuItem>) {
    for item in &menu.items {
        match item {
            OwnedMenuItem::Action {
                name,
                action,
                checked,
                ..
            } => {
                let keys = {
                    let keymap = cx.key_bindings();
                    let keymap = keymap.borrow();
                    keymap
                        .bindings_for_action(action.as_ref())
                        .next()
                        .map(|binding| {
                            let keys = binding.keystrokes().iter();
                            let keys = keys.map(|key| key.unparse(OperatingSystem::Mac));
                            keys.collect::<Vec<_>>().join(" ")
                        })
                };
                items.push(TestMenuItem {
                    path: format!("{path} > {name}"),
                    is_gray: !cx.is_action_available(action.as_ref()),
                    action: action.boxed_clone(),
                    keys,
                    is_checked: *checked,
                });
            }
            OwnedMenuItem::Submenu(submenu) => {
                collect_items(submenu, &format!("{path} > {}", submenu.name), cx, items);
            }
            OwnedMenuItem::Separator | OwnedMenuItem::SystemMenu(_) => {}
        }
    }
}

fn parsed(stroke: &str) -> Keystroke {
    Keystroke::parse_with_os(stroke, OperatingSystem::Mac)
        .unwrap_or_else(|error| panic!("the name of a key must be valid: {error}"))
}

/// GPUI wants a text that lives as long as the process. A test uses few nodes, so the memory that
/// it never gets back is small.
fn selector(node: NodeId) -> &'static str {
    Box::leak(debug_selector(node).into_boxed_str())
}
