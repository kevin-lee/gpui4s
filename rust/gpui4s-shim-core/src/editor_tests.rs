use proptest::collection::vec;
use proptest::prelude::*;

use super::*;

/// An editor with a text. `|` is the cursor, and `[` is the other end of the selection.
fn editor(shown: &str) -> Editor {
    let mut editor = Editor::default();
    let text = shown.replace(['|', '['], "");
    let head = shown.replace('[', "").find('|').expect("a cursor");
    let anchor = shown.replace('|', "").find('[').unwrap_or(head);
    editor.set_text(text, TextUpdate::Replace);
    editor.selection = Selection { anchor, head };
    editor
}

fn shown(editor: &Editor) -> String {
    let Selection { anchor, head } = editor.selection();
    let mut text = editor.text().to_owned();
    if anchor == head {
        text.insert(head, '|');
    } else if anchor < head {
        text.insert(head, '|');
        text.insert(anchor, '[');
    } else {
        text.insert(anchor, '[');
        text.insert(head, '|');
    }
    text
}

fn after(start: &str, act: impl FnOnce(&mut Editor)) -> String {
    let mut editor = editor(start);
    act(&mut editor);
    shown(&editor)
}

#[test]
fn the_cursor_moves_over_whole_characters_and_words() {
    use Movement::{End, Left, Right, Start, WordLeft, WordRight};
    for (start, movement, extends, expected) in [
        ("a|b", Left, false, "|ab"),
        ("|ab", Left, false, "|ab"),
        ("a|b", Right, false, "ab|"),
        ("ab|", Right, false, "ab|"),
        ("👨‍👩‍👧|", Left, false, "|👨‍👩‍👧"),
        ("|🇰🇷🇦🇺", Right, false, "🇰🇷|🇦🇺"),
        ("e\u{301}|", Left, false, "|e\u{301}"),
        // A syllable of separate letters.
        (
            "\u{1112}\u{1161}\u{11ab}|",
            Left,
            false,
            "|\u{1112}\u{1161}\u{11ab}",
        ),
        ("한|글", Right, false, "한글|"),
        ("[ab|c", Left, false, "|abc"),
        ("|ab[c", Right, false, "ab|c"),
        ("[ab|c", Right, false, "ab|c"),
        ("a|bc", Right, true, "a[b|c"),
        ("a[b|c", Left, true, "a|bc"),
        ("a|bc", Left, true, "|a[bc"),
        ("one two|", WordLeft, false, "one |two"),
        ("one |two", WordLeft, false, "|one two"),
        ("|one, two", WordRight, false, "one|, two"),
        ("one|, two", WordRight, false, "one, two|"),
        ("one  |", WordRight, false, "one  |"),
        ("a|b", Start, true, "|a[b"),
        ("a|b", End, false, "ab|"),
    ] {
        let result = after(start, |editor| editor.move_cursor(movement, extends));
        assert_eq!(result, expected, "{start} {movement:?} {extends}");
    }
}

#[test]
fn a_place_inside_a_character_is_its_start() {
    assert_eq!(after("|a한b", |editor| editor.move_to(2, false)), "a|한b");
    assert_eq!(after("a|한b", |editor| editor.move_to(99, true)), "a[한b|");
}

#[test]
fn a_word_is_selected_from_each_of_its_places() {
    for at in 4..7 {
        assert_eq!(
            after("|one two.", |editor| editor.select_word(at)),
            "one [two|."
        );
    }
    assert_eq!(after("|one", |editor| editor.select_word(3)), "[one|");
    assert_eq!(after("|", |editor| editor.select_word(0)), "|");
    assert_eq!(after("a|b", Editor::select_all), "[ab|");
}

#[test]
fn typing_and_deleting_use_the_selection_first() {
    assert_eq!(after("a|c", |editor| editor.insert(None, "b")), "ab|c");
    assert_eq!(after("a[xx|c", |editor| editor.insert(None, "b")), "ab|c");
    assert_eq!(after("|xx[c", |editor| editor.insert(None, "")), "|c");
    // The platform counts 😀 as 2.
    let replaced = after("😀ab|", |editor| editor.insert(Some(&(2..3)), "한"));
    assert_eq!(replaced, "😀한|b");
    for (start, movement, expected) in [
        ("ab|", Movement::Left, "a|"),
        ("|ab", Movement::Left, "|ab"),
        ("|ab", Movement::Right, "|b"),
        ("한👨‍👩‍👧|", Movement::Left, "한|"),
        ("[ab|c", Movement::Left, "|c"),
        ("one two|", Movement::WordLeft, "one |"),
        ("one two|x", Movement::Start, "|x"),
        ("|one two", Movement::WordRight, "| two"),
    ] {
        let result = after(start, |editor| editor.delete(movement));
        assert_eq!(result, expected, "{start} {movement:?}");
    }
}

#[test]
fn the_ime_changes_its_text_until_it_is_done() {
    let mut editor = editor("a|b");
    for (text, expected) in [("ㅎ", "aㅎ|b"), ("하", "a하|b"), ("한", "a한|b")] {
        editor.mark(None, text, None);
        assert_eq!(shown(&editor), expected);
        assert_eq!(editor.marked(), Some(1..1 + text.len()));
    }
    editor.insert(None, "한");
    assert_eq!(editor.marked(), None);
    editor.mark(None, "ㄱ", Some(&(0..1)));
    assert_eq!(shown(&editor), "a한[ㄱ|b");

    editor.unmark();
    assert_eq!(
        (shown(&editor).as_str(), editor.marked()),
        ("a한[ㄱ|b", None)
    );

    // An IME that a person cancels.
    editor.mark(None, "ㄴ", None);
    editor.mark(None, "", None);
    assert_eq!((shown(&editor).as_str(), editor.marked()), ("a한|b", None));
}

#[test]
fn undo_goes_back_word_by_word_and_redo_goes_forward() {
    let mut editor = editor("|");
    for text in ["o", "n", "e", " ", "t", "w", "o"] {
        editor.insert(None, text);
    }
    editor.delete(Movement::Left);
    editor.delete(Movement::Left);
    let states = ["one t|", "one two|", "one|", "|"];
    for state in &states[1..] {
        editor.undo();
        assert_eq!(&shown(&editor), state);
    }
    editor.undo();
    assert_eq!(shown(&editor), "|");
    for state in states.iter().rev().skip(1) {
        editor.redo();
        assert_eq!(&shown(&editor), state);
    }
    editor.redo();
    assert_eq!(shown(&editor), "one t|");

    // A new change makes redo impossible.
    editor.undo();
    editor.insert(None, "!");
    editor.redo();
    assert_eq!(shown(&editor), "one two!|");
}

#[test]
fn a_moved_cursor_a_paste_and_a_selection_start_a_new_step() {
    let mut editor = editor("|");
    editor.insert(None, "a");
    editor.move_cursor(Movement::Left, false);
    editor.insert(None, "b");
    editor.insert_as_step("PASTE");
    editor.insert(None, "c");
    editor.select_all();
    editor.insert(None, "d");
    for expected in ["[bPASTEca|", "bPASTE|a", "b|a", "|a", "|"] {
        editor.undo();
        assert_eq!(shown(&editor), expected);
    }
}

#[test]
fn a_whole_word_of_the_ime_is_one_step_and_a_cancelled_one_is_none() {
    let mut editor = editor("|");
    for (text, done) in [("ㅎ", false), ("한", true), ("ㄱ", false), ("글", true)] {
        editor.mark(None, text, None);
        if done {
            editor.insert(None, text);
        }
    }
    editor.move_cursor(Movement::Left, false);
    editor.mark(None, "ㅋ", None);
    editor.mark(None, "", None);
    assert_eq!(shown(&editor), "한|글");
    editor.undo();
    assert_eq!(shown(&editor), "|");
    editor.redo();
    assert_eq!(editor.text(), "한글");
}

#[test]
fn the_number_of_undo_steps_has_a_limit() {
    let mut editor = editor("|");
    for _ in 0..=MAX_UNDO_STEPS {
        editor.insert_as_step("a");
    }
    for _ in 0..=MAX_UNDO_STEPS {
        editor.undo();
    }
    assert_eq!(editor.text(), "a");
}

#[test]
fn the_cursor_stays_at_its_character_when_the_model_changes_the_text() {
    for (start, text, expected) in [
        ("ab|", "AB", "AB|"),
        ("a|b", "AB", "A|B"),
        ("12a|", "12", "12|"),
        ("1a|2", "12", "1|2"),
        ("1|2", "x12", "x1|2"),
        ("one |two", "one more two", "one |more two"),
        ("one t|wo", "one more two", "one more t|wo"),
        ("abc|", "", "|"),
        ("|abc", "x", "|x"),
        ("a[b|c", "a-b-c", "a[-b-|c"),
        ("e|", "e\u{301}", "|e\u{301}"),
    ] {
        let result = after(start, |editor| {
            editor.set_text(text.to_owned(), TextUpdate::Correct);
        });
        assert_eq!(result, expected, "{start} to {text}");
    }
}

#[test]
fn undo_works_after_a_correction_and_not_after_a_new_text() {
    let mut corrected = editor("|");
    corrected.insert(None, "a");
    corrected.set_text("A".to_owned(), TextUpdate::Correct);
    corrected.insert(None, "b");
    corrected.set_text("AB".to_owned(), TextUpdate::Correct);
    corrected.undo();
    assert_eq!(shown(&corrected), "|");
    corrected.redo();
    assert_eq!(shown(&corrected), "AB|");

    let mut replaced = editor("|");
    replaced.insert(None, "a");
    replaced.undo();
    replaced.set_text("new".to_owned(), TextUpdate::Replace);
    replaced.undo();
    replaced.redo();
    assert_eq!(replaced.text(), "new");
}

#[test]
fn a_change_at_another_place_is_not_part_of_a_korean_syllable_with_no_mark() {
    let mut editor = editor("a |");
    editor.insert_letter(None, "하");
    assert_eq!((editor.unfinished(), editor.marked()), (Some(2..5), None));
    editor.insert_as_step("X");
    assert_eq!(
        (shown(&editor).as_str(), editor.unfinished()),
        ("a 하X|", None)
    );
    editor.undo();
    assert_eq!(shown(&editor), "a 하|");
}

#[test]
fn a_text_for_an_empty_field_has_the_cursor_at_its_end() {
    for update in [TextUpdate::Replace, TextUpdate::Correct] {
        let mut editor = editor("|");
        editor.set_text("한 a".to_owned(), update);
        assert_eq!(shown(&editor), "한 a|");
    }
}

#[test]
fn utf16_places_are_correct_for_each_kind_of_character() {
    let editor = editor("a한😀b|");
    for (utf16, bytes) in [(0..1, 0..1), (1..2, 1..4), (2..4, 4..8), (4..5, 8..9)] {
        assert_eq!(editor.range_from_utf16(&utf16), bytes);
        assert_eq!(editor.range_to_utf16(&bytes), utf16);
    }
    assert_eq!(editor.range_from_utf16(&(3..99)), 8..9);
    #[expect(clippy::reversed_empty_ranges)]
    let reversed = 4..1;
    assert_eq!(editor.range_from_utf16(&reversed), 8..8);
}

#[derive(Debug, Clone)]
enum Act {
    Insert(Option<Range<usize>>, String),
    Mark(Option<Range<usize>>, String, Option<Range<usize>>),
    Unmark,
    Move(Movement, bool),
    MoveTo(usize, bool),
    Delete(Movement),
    SelectWord(usize),
    Undo,
    Redo,
    SetText(String, TextUpdate),
}

fn any_act() -> impl Strategy<Value = Act> {
    let text = || "[a 한ㅎ😀\u{301}\u{200d}\n]{0,4}";
    let range = || prop::option::of((0_usize..8, 0_usize..8).prop_map(|(a, b)| a..b));
    let movement = || {
        use Movement::*;
        prop::sample::select(vec![Left, Right, WordLeft, WordRight, Start, End])
    };
    prop_oneof![
        3 => (range(), text()).prop_map(|(range, text)| Act::Insert(range, text)),
        3 => (range(), text(), range())
            .prop_map(|(range, text, selected)| Act::Mark(range, text, selected)),
        1 => Just(Act::Unmark),
        2 => (movement(), any::<bool>()).prop_map(|(to, extends)| Act::Move(to, extends)),
        1 => (0_usize..20, any::<bool>()).prop_map(|(at, extends)| Act::MoveTo(at, extends)),
        2 => movement().prop_map(Act::Delete),
        1 => (0_usize..20).prop_map(Act::SelectWord),
        1 => Just(Act::Undo),
        1 => Just(Act::Redo),
        1 => (text(), prop::sample::select(TextUpdate::ALL))
            .prop_map(|(text, update)| Act::SetText(text, update)),
    ]
}

proptest! {
    /// A wrong place would make Rust panic when the editor cuts the text there.
    #[test]
    fn random_acts_keep_each_place_inside_the_text(acts in vec(any_act(), 0..40)) {
        let mut editor = Editor::default();
        for act in acts {
            match act {
                Act::Insert(range, text) => editor.insert(range.as_ref(), &text),
                Act::Mark(range, text, selected) => {
                    editor.mark(range.as_ref(), &text, selected.as_ref());
                }
                Act::Unmark => editor.unmark(),
                Act::Move(movement, extends) => editor.move_cursor(movement, extends),
                Act::MoveTo(at, extends) => editor.move_to(at, extends),
                Act::Delete(movement) => editor.delete(movement),
                Act::SelectWord(at) => editor.select_word(at),
                Act::Undo => editor.undo(),
                Act::Redo => editor.redo(),
                Act::SetText(text, update) => editor.set_text(text, update),
            }
            let marked = editor.marked().unwrap_or(0..0);
            for at in [editor.selection.anchor, editor.selection.head, marked.start, marked.end] {
                prop_assert!(editor.text.is_char_boundary(at), "{at} in {:?}", editor.text);
            }
        }
    }
}
