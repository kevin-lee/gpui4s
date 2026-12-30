use gpui::OperatingSystem;

use super::*;

fn parsed(stroke: &str) -> Keystroke {
    Keystroke::parse_with_os(stroke, OperatingSystem::Mac).expect("a valid key")
}

fn action_of(stroke: &str, is_mac: bool) -> Option<Action> {
    match use_of(&parsed(stroke), is_mac) {
        Some(KeyUse::Do(action)) => Some(action),
        Some(KeyUse::Text) => panic!("{stroke} types a text"),
        None => None,
    }
}

#[test]
fn each_key_does_what_it_does_in_other_apps_of_the_system() {
    use Movement::{End, Left, Right, Start, WordLeft, WordRight};
    let both = [
        ("left", go(Left, false)),
        ("shift-right", go(Right, true)),
        ("up", go(Start, false)),
        ("down", go(End, false)),
        ("shift-home", go(Start, true)),
        ("end", go(End, false)),
        ("backspace", Action::Delete(Left)),
        ("shift-backspace", Action::Delete(Left)),
        ("delete", Action::Delete(Right)),
    ];
    let mac = [
        ("cmd-left", go(Start, false)),
        ("cmd-shift-right", go(End, true)),
        ("alt-left", go(WordLeft, false)),
        ("alt-shift-right", go(WordRight, true)),
        ("cmd-backspace", Action::Delete(Start)),
        ("alt-backspace", Action::Delete(WordLeft)),
        ("alt-delete", Action::Delete(WordRight)),
        ("cmd-a", Action::SelectAll),
        ("cmd-c", Action::Copy),
        ("cmd-x", Action::Cut),
        ("cmd-v", Action::Paste),
        ("cmd-z", Action::Undo),
        ("cmd-shift-z", Action::Redo),
    ];
    let other = [
        ("ctrl-left", go(WordLeft, false)),
        ("ctrl-shift-right", go(WordRight, true)),
        ("ctrl-backspace", Action::Delete(WordLeft)),
        ("ctrl-delete", Action::Delete(WordRight)),
        ("ctrl-a", Action::SelectAll),
        ("ctrl-c", Action::Copy),
        ("ctrl-v", Action::Paste),
        ("ctrl-z", Action::Undo),
        ("ctrl-shift-z", Action::Redo),
        ("ctrl-y", Action::Redo),
    ];
    for (stroke, action) in both.iter().chain(&mac) {
        assert_eq!(action_of(stroke, true), Some(*action), "{stroke}");
    }
    for (stroke, action) in both.iter().chain(&other) {
        assert_eq!(action_of(stroke, false), Some(*action), "{stroke}");
    }
}

#[test]
fn the_app_gets_the_keys_that_the_field_does_not_use() {
    for stroke in [
        "enter",
        "shift-enter",
        "escape",
        "pageup",
        "f1",
        "cmd-s",
        "cmd-shift-a",
        "ctrl-a",
        "ctrl-left",
        "cmd-y",
        "cmd-alt-c",
    ] {
        assert_eq!(use_of(&parsed(stroke), true), None, "{stroke}");
    }
    for stroke in ["ctrl-s", "cmd-a", "cmd-left"] {
        assert_eq!(use_of(&parsed(stroke), false), None, "{stroke}");
    }
    let enter = Keystroke {
        key_char: Some("\n".to_owned()),
        ..parsed("enter")
    };
    assert_eq!(use_of(&enter, true), None);
}

#[test]
fn a_key_that_types_is_for_the_field() {
    for stroke in [
        "a",
        "shift-a->A",
        "space-> ",
        "alt-s->ß",
        "ㅎ",
        "한->한",
        "process",
    ] {
        assert_eq!(
            use_of(&parsed(stroke), true),
            Some(KeyUse::Text),
            "{stroke}"
        );
    }
    // AltGr on Windows.
    let at = use_of(&parsed("ctrl-alt-q->@"), false);
    assert_eq!(at, Some(KeyUse::Text));
}

#[test]
fn a_line_break_becomes_a_space() {
    assert_eq!(one_line("a\r\nb\nc\td\u{2028}e\u{0}"), "a b c d e");
    assert!(is_control("\n") && is_control("\r\n"));
    assert!(!is_control("") && !is_control("a\n"));
}

#[test]
fn the_line_moves_the_shortest_way_so_that_the_cursor_shows() {
    let scroll = |cursor: f32, line: f32, scroll: f32| {
        f32::from(scroll_to(px(cursor), px(line), px(100.0), px(scroll)))
    };
    let width = f32::from(CURSOR_WIDTH);
    assert_eq!(scroll(50.0, 80.0, 0.0), 0.0);
    assert_eq!(scroll(200.0, 200.0, 0.0), 100.0 + width);
    assert_eq!(scroll(150.0, 200.0, 80.0), 80.0, "it shows already");
    assert_eq!(scroll(20.0, 200.0, 80.0), 20.0);
    assert_eq!(scroll(50.0, 50.0, 80.0), 0.0, "the text is short now");
    assert_eq!(scroll(120.0, 120.0, 80.0), 20.0 + width);
}

#[test]
fn a_text_for_an_older_change_is_ignored_and_a_text_during_the_ime_waits() {
    let answer = |revision, text: &str| FieldText {
        revision: TextRevision(revision),
        update: TextUpdate::Correct,
        text: text.to_owned(),
    };
    let mut field = Field::default();
    for (at, text) in (1..).zip(["a", "b"]) {
        let changed = field.change(|editor| editor.insert(None, text));
        assert_eq!(
            changed.map(|changed| changed.revision),
            Some(TextRevision(at))
        );
    }
    field.set_text(answer(1, "A"));
    assert_eq!(field.editor.text(), "ab");
    field.set_text(answer(2, "AB"));
    assert_eq!(field.editor.text(), "AB");

    field.change(|editor| editor.mark(None, "ㅎ", None));
    field.set_text(answer(3, "ABx"));
    assert_eq!(field.editor.text(), "ABㅎ");
    // The next change makes the answer old.
    field.change(|editor| editor.mark(None, "하", None));
    assert!(field.held.is_none());
    field.set_text(answer(4, "ABy"));
    let done = field.change(|editor| editor.insert(None, "하"));
    assert!(done.is_none(), "the text is the same");
    assert_eq!(field.editor.text(), "ABy");
}
