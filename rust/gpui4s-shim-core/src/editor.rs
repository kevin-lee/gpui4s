//! The text of a text field, and what a person does with it: typing, the cursor, the selection, the
//! text of the Input Method Editor (IME) that is not finished, and undo.
//!
//! It knows nothing about GPUI, and it accepts line breaks, so a field with more than one line can use
//! it too. All places are byte offsets into the text, except where a name says `utf16`. The platforms
//! count in UTF-16 code units.

use std::ops::Range;

use unicode_segmentation::{GraphemeCursor, UnicodeSegmentation};

use crate::protocol::TextUpdate;

/// The number of steps that a person can undo.
const MAX_UNDO_STEPS: usize = 200;

/// The selected text is between the 2 places. They are equal when nothing is selected.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub(crate) struct Selection {
    /// Where the selection started. It stays when a person makes the selection larger or smaller.
    pub anchor: usize,
    /// Where the cursor is.
    pub head: usize,
}

impl Selection {
    pub fn cursor(at: usize) -> Self {
        Self {
            anchor: at,
            head: at,
        }
    }

    pub fn range(self) -> Range<usize> {
        self.anchor.min(self.head)..self.anchor.max(self.head)
    }

    pub fn is_empty(self) -> bool {
        self.anchor == self.head
    }
}

/// Where the cursor goes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Movement {
    /// One character as a person sees it, for example a whole emoji or a whole Korean syllable.
    Left,
    Right,
    WordLeft,
    WordRight,
    Start,
    End,
}

/// Changes of the same kind that follow each other are one step for undo.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EditKind {
    Typing,
    Deleting,
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct Snapshot {
    text: String,
    selection: Selection,
}

/// The text of the IME that is not finished.
#[derive(Debug, Clone, PartialEq, Eq)]
struct Unfinished {
    range: Range<usize>,
    /// The platform said that the text is not finished. For Korean text, macOS often does not.
    is_marked: bool,
}

#[derive(Debug, Clone, Default)]
pub(crate) struct Editor {
    text: String,
    selection: Selection,
    unfinished: Option<Unfinished>,
    undo: Vec<Snapshot>,
    redo: Vec<Snapshot>,
    /// `None` when the next change starts a new step.
    last_edit: Option<EditKind>,
}

impl Editor {
    pub fn text(&self) -> &str {
        &self.text
    }

    pub fn selection(&self) -> Selection {
        self.selection
    }

    pub fn selected_text(&self) -> &str {
        &self.text[self.selection.range()]
    }

    /// The unfinished text that the platform knows about.
    pub fn marked(&self) -> Option<Range<usize>> {
        let unfinished = self.unfinished.as_ref()?;
        unfinished.is_marked.then(|| unfinished.range.clone())
    }

    /// The text that the IME can still change, with a mark of the platform or without one.
    pub fn unfinished(&self) -> Option<Range<usize>> {
        Some(self.unfinished.as_ref()?.range.clone())
    }

    // The cursor and the selection

    pub fn move_cursor(&mut self, movement: Movement, extends: bool) {
        let range = self.selection.range();
        let head = match movement {
            // As in other text fields, the cursor goes to the end of the selection.
            Movement::Left if !extends && !range.is_empty() => range.start,
            Movement::Right if !extends && !range.is_empty() => range.end,
            _ => self.target(movement),
        };
        self.move_to(head, extends);
    }

    /// Puts the cursor at the nearest place that is not inside a character.
    pub fn move_to(&mut self, at: usize, extends: bool) {
        let head = self.boundary_at(at);
        self.select(Selection {
            anchor: if extends { self.selection.anchor } else { head },
            head,
        });
    }

    pub fn select_all(&mut self) {
        self.select(Selection {
            anchor: 0,
            head: self.text.len(),
        });
    }

    /// Selects the word, the spaces or the sign at this place.
    pub fn select_word(&mut self, at: usize) {
        let segment = self
            .text
            .split_word_bound_indices()
            .map(|(start, word)| start..start + word.len())
            .find(|word| at < word.end);
        // After the last character, it is the last word.
        let word = segment.or_else(|| {
            let (start, word) = self.text.split_word_bound_indices().next_back()?;
            Some(start..start + word.len())
        });
        if let Some(word) = word {
            self.select(Selection {
                anchor: word.start,
                head: word.end,
            });
        }
    }

    pub fn select_utf16(&mut self, range: &Range<usize>) {
        let range = self.range_from_utf16(range);
        self.select(Selection {
            anchor: range.start,
            head: range.end,
        });
    }

    fn select(&mut self, selection: Selection) {
        if self.selection != selection {
            self.selection = selection;
            self.last_edit = None;
        }
    }

    fn target(&self, movement: Movement) -> usize {
        let head = self.selection.head;
        let words = || {
            self.text
                .split_word_bound_indices()
                .filter(|(_, word)| word.chars().any(char::is_alphanumeric))
        };
        match movement {
            Movement::Left => GraphemeCursor::new(head, self.text.len(), true)
                .prev_boundary(&self.text, 0)
                .ok()
                .flatten()
                .unwrap_or(0),
            Movement::Right => GraphemeCursor::new(head, self.text.len(), true)
                .next_boundary(&self.text, 0)
                .ok()
                .flatten()
                .unwrap_or(self.text.len()),
            Movement::WordLeft => words()
                .map(|(start, _)| start)
                .take_while(|start| *start < head)
                .last()
                .unwrap_or(0),
            Movement::WordRight => words()
                .map(|(start, word)| start + word.len())
                .find(|end| *end > head)
                .unwrap_or(self.text.len()),
            Movement::Start => 0,
            Movement::End => self.text.len(),
        }
    }

    /// The last place before `at`, or `at` itself, that is not inside a character.
    fn boundary_at(&self, at: usize) -> usize {
        let at = at.min(self.text.len());
        self.text
            .grapheme_indices(true)
            .map(|(start, _)| start)
            .chain([self.text.len()])
            .take_while(|start| *start <= at)
            .last()
            .unwrap_or(0)
    }

    // The changes of a person

    /// Puts a text in the place of the range, or of the text that the IME did not finish, or of the
    /// selection. The IME is done after it.
    pub fn insert(&mut self, range_utf16: Option<&Range<usize>>, text: &str) {
        self.replace_unfinished(range_utf16, text);
        self.unfinished = None;
    }

    /// As [`Editor::insert`], for a platform that types a Korean syllable with no mark: it puts `ㅎ`, then
    /// `하` and then `한` in the same place. So one Korean letter or syllable is not finished after it.
    pub fn insert_letter(&mut self, range_utf16: Option<&Range<usize>>, text: &str) {
        let was_marked = self.marked().is_some();
        let range = self.replace_unfinished(range_utf16, text);
        self.unfinished = (!was_marked && is_korean_letter(text)).then_some(Unfinished {
            range,
            is_marked: false,
        });
    }

    /// Gives the place of the new text. The cursor is at its end.
    fn replace_unfinished(
        &mut self,
        range_utf16: Option<&Range<usize>>,
        text: &str,
    ) -> Range<usize> {
        let range = self.replaced_range(range_utf16);
        if self.marked().is_none() && self.unfinished() != Some(range.clone()) {
            // Another place, so this is a new change.
            self.unfinished = None;
        }
        self.record_typing(&range, text);
        self.replace(&range, text);
        let end = range.start + text.len();
        self.selection = Selection::cursor(end);
        range.start..end
    }

    /// A paste or a cut is always its own step for undo.
    pub fn insert_as_step(&mut self, text: &str) {
        self.last_edit = None;
        self.insert(None, text);
        self.last_edit = None;
    }

    /// As [`Editor::insert`], but the IME can still change the text. `selected_utf16` counts from the
    /// start of the new text.
    pub fn mark(
        &mut self,
        range_utf16: Option<&Range<usize>>,
        text: &str,
        selected_utf16: Option<&Range<usize>>,
    ) {
        let range = self.replace_unfinished(range_utf16, text);
        if let Some(selected) = selected_utf16 {
            self.selection = Selection {
                anchor: range.start + from_utf16(text, selected.start),
                head: range.start + from_utf16(text, selected.end.max(selected.start)),
            };
        }
        self.unfinished = (!text.is_empty()).then_some(Unfinished {
            range,
            is_marked: true,
        });
    }

    /// The text of the IME stays, and it is finished now.
    pub fn unmark(&mut self) {
        self.unfinished = None;
    }

    /// Deletes the selection, or the text from the cursor to the target of the movement.
    pub fn delete(&mut self, movement: Movement) {
        let range = if self.selection.is_empty() {
            let selection = Selection {
                anchor: self.selection.head,
                head: self.target(movement),
            };
            selection.range()
        } else {
            self.selection.range()
        };
        if !range.is_empty() {
            self.record(EditKind::Deleting, !self.selection.is_empty());
            self.replace(&range, "");
            self.unfinished = None;
            self.selection = Selection::cursor(range.start);
        }
    }

    pub fn undo(&mut self) {
        let current = self.snapshot();
        if let Some(before) = pop_other(&mut self.undo, &self.text) {
            self.redo.push(current);
            self.restore(before);
        }
    }

    pub fn redo(&mut self) {
        let current = self.snapshot();
        if let Some(after) = pop_other(&mut self.redo, &self.text) {
            self.undo.push(current);
            self.restore(after);
        }
    }

    fn snapshot(&self) -> Snapshot {
        Snapshot {
            text: self.text.clone(),
            selection: self.selection,
        }
    }

    fn restore(&mut self, snapshot: Snapshot) {
        self.text = snapshot.text;
        self.selection = snapshot.selection;
        self.unfinished = None;
        self.last_edit = None;
    }

    fn replaced_range(&self, range_utf16: Option<&Range<usize>>) -> Range<usize> {
        range_utf16
            .map(|range| self.range_from_utf16(range))
            .or_else(|| self.marked())
            .unwrap_or_else(|| self.selection.range())
    }

    fn replace(&mut self, range: &Range<usize>, text: &str) {
        self.text.replace_range(range.clone(), text);
    }

    /// All changes of the IME until it is done are one step, together with the typing before it. A
    /// space after a word starts a new step, so a person can undo word by word.
    fn record_typing(&mut self, range: &Range<usize>, text: &str) {
        if self.unfinished.is_none() {
            let starts_with_space = text.starts_with(char::is_whitespace);
            let follows_word = self.text[..range.start]
                .chars()
                .next_back()
                .is_some_and(|before| !before.is_whitespace());
            let starts_step = !range.is_empty() || (starts_with_space && follows_word);
            self.record(EditKind::Typing, starts_step);
        }
    }

    fn record(&mut self, kind: EditKind, starts_step: bool) {
        if starts_step || self.last_edit != Some(kind) {
            if self.undo.len() == MAX_UNDO_STEPS {
                self.undo.remove(0);
            }
            self.undo.push(self.snapshot());
        }
        self.redo.clear();
        self.last_edit = Some(kind);
    }

    // The text of the model

    /// Shows the text of the model. The cursor and the selection stay at the same characters when
    /// these are still there. In an empty field, the cursor goes to the end of the new text, as in a
    /// browser. The text of the IME must be finished.
    pub fn set_text(&mut self, text: String, update: TextUpdate) {
        if update == TextUpdate::Replace {
            self.undo.clear();
            self.redo.clear();
            self.last_edit = None;
        }
        if text != self.text {
            let was_empty = self.text.is_empty();
            let moved = |at| {
                if was_empty {
                    text.len()
                } else {
                    moved_place(&self.text, &text, at)
                }
            };
            let selection = Selection {
                anchor: moved(self.selection.anchor),
                head: moved(self.selection.head),
            };
            self.text = text;
            self.unfinished = None;
            self.selection = Selection {
                anchor: self.boundary_at(selection.anchor),
                head: self.boundary_at(selection.head),
            };
        }
    }

    // UTF-16

    pub fn range_from_utf16(&self, range: &Range<usize>) -> Range<usize> {
        let start = from_utf16(&self.text, range.start);
        start..from_utf16(&self.text, range.end).max(start)
    }

    pub fn range_to_utf16(&self, range: &Range<usize>) -> Range<usize> {
        let count = |text: &str| text.encode_utf16().count();
        let start = count(&self.text[..range.start]);
        start..start + count(&self.text[range.clone()])
    }
}

/// If the text is one Korean syllable, or one letter such as `ㅎ` or `ㅠ`. An old syllable can have more
/// than one code point.
fn is_korean_letter(text: &str) -> bool {
    let is_korean = |character| {
        matches!(character,
            '\u{1100}'..='\u{11ff}'
            | '\u{3131}'..='\u{318e}'
            | '\u{a960}'..='\u{a97c}'
            | '\u{ac00}'..='\u{d7a3}'
            | '\u{d7b0}'..='\u{d7fb}')
    };
    text.graphemes(true).count() == 1 && text.chars().all(is_korean)
}

/// Takes the last snapshot that has a different text. An IME that a person cancelled leaves one with
/// the same text.
fn pop_other(snapshots: &mut Vec<Snapshot>, text: &str) -> Option<Snapshot> {
    while let Some(snapshot) = snapshots.pop() {
        if snapshot.text != text {
            return Some(snapshot);
        }
    }
    None
}

/// The byte offset for an offset in UTF-16 code units. A number that is too large gives the end, and
/// one inside a character gives the place after it.
fn from_utf16(text: &str, utf16: usize) -> usize {
    let mut units = 0;
    for (at, character) in text.char_indices() {
        if units >= utf16 {
            return at;
        }
        units += character.len_utf16();
    }
    text.len()
}

/// The place in the new text for a place in the old text. Before and after the part that changed, it
/// is the same character. In that part, it is the same number of characters from its start.
fn moved_place(old: &str, new: &str, at: usize) -> usize {
    let common = |pairs: &mut dyn Iterator<Item = (char, char)>| -> usize {
        pairs
            .take_while(|(old, new)| old == new)
            .map(|(old, _)| old.len_utf8())
            .sum()
    };
    let start = common(&mut old.chars().zip(new.chars()));
    if at <= start {
        return at;
    }
    let end = common(&mut old[start..].chars().rev().zip(new[start..].chars().rev()));
    if at >= old.len() - end {
        return at + new.len() - old.len();
    }
    let characters = old[start..at].chars().count();
    let changed = &new[start..new.len() - end];
    let inside: usize = changed.chars().take(characters).map(char::len_utf8).sum();
    start + inside
}

#[cfg(test)]
#[path = "editor_tests.rs"]
mod tests;
