//! A text field in a test window: typing, the keys, the mouse, the Input Method Editor (IME), the
//! clipboard, and the text of the model.

use gpui::MouseButton;

use super::*;
use crate::app::FieldState;
use crate::protocol::{Focusability, RequestId, TextRevision, TextUpdate};

const FIELD: NodeId = NodeId(2);

/// What a person does.
type Act = fn(&TestApp);

fn set_text(id: u64, revision: u64, update: TextUpdate, text: &str) -> Command {
    Command::SetFieldText {
        id: NodeId(id),
        revision: TextRevision(revision),
        update,
        text: text.to_owned(),
    }
}

fn focus(id: u64) -> Command {
    Command::FocusNode { id: NodeId(id) }
}

fn tab_stop(id: u64) -> Command {
    Command::SetFocusability {
        id: NodeId(id),
        focusability: Focusability::TabStop { index: 0 },
    }
}

fn field(id: u64) -> Vec<Command> {
    vec![
        create(id, NodeKind::TextField),
        style(id, vec![StyleProperty::Width(length(100.0))]),
        tab_stop(id),
    ]
}

fn changed(revision: u64, text: &str) -> Event {
    Event::TextChanged {
        node: FIELD,
        revision: TextRevision(revision),
        text: text.to_owned(),
    }
}

/// The window 1 shows 1, a column with the text field 2 of 100 pixels and the box 3 of 100 x 50 pixels.
/// The field has the focus.
fn field_app_with(commands: &[Command], react: Reaction) -> (Scala, TestApp) {
    let mut config = vec![
        create(1, NodeKind::Div),
        style(
            1,
            vec![
                StyleProperty::Display(Display::Flex),
                StyleProperty::FlexDirection(FlexDirection::Column),
            ],
        ),
        create(3, NodeKind::Div),
        style(3, vec![StyleProperty::Height(length(50.0))]),
        tab_stop(3),
    ];
    config.extend(field(2));
    config.extend([insert(1, 0, 2), insert(1, 1, 3)]);
    config.extend_from_slice(commands);
    config.push(open(1, 1));
    let scala = Scala::new(&config, react);
    let app = TestApp::launch(&scala.shim);
    send(&scala, &app, &[focus(2)]);
    scala.forget();
    (scala, app)
}

fn field_app(commands: &[Command]) -> (Scala, TestApp) {
    field_app_with(commands, no_reaction)
}

fn state(scala: &Scala) -> FieldState {
    scala.shim.field_state(FIELD).expect("the field exists")
}

/// The text with the cursor as `|`, and the other end of the selection as `[`.
fn shown(scala: &Scala) -> String {
    let FieldState {
        text, anchor, head, ..
    } = state(scala);
    let mut units: Vec<u16> = text.encode_utf16().collect();
    let marks = match anchor.cmp(&head) {
        std::cmp::Ordering::Equal => vec![(head, '|')],
        std::cmp::Ordering::Less => vec![(head, '|'), (anchor, '[')],
        std::cmp::Ordering::Greater => vec![(anchor, '['), (head, '|')],
    };
    for (at, mark) in marks {
        units.insert(at, mark as u16);
    }
    String::from_utf16(&units).expect("valid text")
}

#[test]
fn each_typed_character_shows_and_reaches_scala_with_its_number() {
    let (scala, app) = field_app(&[Command::SetPlaceholder {
        id: FIELD,
        text: "Name".to_owned(),
    }]);
    assert_eq!(scala.shim.drawn_texts(), ["Name"]);

    app.type_text("a 한");
    assert_eq!(
        scala.events(),
        [changed(1, "a"), changed(2, "a "), changed(3, "a 한")]
    );
    assert_eq!(scala.shim.drawn_texts(), ["a 한"]);
    assert_eq!(shown(&scala), "a 한|");
    app.end();
}

#[test]
fn the_keys_change_the_text_and_the_selection() {
    let (scala, app) = field_app(&[]);
    app.type_text("one two");
    for (key, expected) in [
        ("backspace", "one tw|"),
        ("alt-left", "one |tw"),
        ("shift-left", "one| [tw"),
        ("delete", "one|tw"),
        ("cmd-shift-right", "one[tw|"),
        ("left", "one|tw"),
        ("up", "|onetw"),
        ("shift-down", "[onetw|"),
        ("cmd-z", "one| [tw"),
        // Redo gives the selection back that was there before undo.
        ("cmd-shift-z", "[onetw|"),
        ("cmd-a", "[onetw|"),
        ("backspace", "|"),
    ] {
        app.key(key);
        assert_eq!(shown(&scala), expected, "{key}");
    }
    app.end();
}

#[test]
fn no_node_gets_a_key_of_the_field_and_the_other_keys_go_to_the_nodes() {
    let keys = &[EventKind::KeyDown, EventKind::KeyUp];
    let (scala, app) = field_app(&[listen_to(1, keys), listen_to(2, keys), listen_to(3, keys)]);
    app.type_text("a b");
    for key in [
        "left",
        "down",
        "backspace",
        "delete",
        "cmd-c",
        "cmd-v",
        "cmd-z",
        "ㅎ",
    ] {
        app.key(key);
    }
    let is_key = |event: &Event| matches!(event, Event::KeyDown { .. } | Event::KeyUp { .. });
    assert!(!scala.events().iter().any(is_key));

    scala.forget();
    app.type_text("\n");
    app.key("escape");
    let nodes: Vec<(u64, String)> = scala
        .events()
        .iter()
        .map(|event| match event {
            Event::KeyDown {
                node, keystroke, ..
            } => (node.0, keystroke.key.clone()),
            Event::KeyUp { node, keystroke } => (node.0, format!("{} up", keystroke.key)),
            other => panic!("Enter does not change the text: {other:?}"),
        })
        .collect();
    let expected = [
        (2, "enter"),
        (1, "enter"),
        (2, "escape"),
        (1, "escape"),
        (2, "escape up"),
        (1, "escape up"),
    ];
    assert_eq!(nodes, expected.map(|(node, key)| (node, key.to_owned())));

    // The same keys go to the nodes when something else has the focus.
    send(&scala, &app, &[focus(3)]);
    scala.forget();
    app.key("backspace");
    assert_eq!(scala.events().len(), 4);
    app.end();
}

#[test]
fn enter_and_space_do_not_click_a_field_and_the_mouse_does() {
    let (scala, app) = field_app(&[listen(2)]);
    let mut app = app;
    app.key("enter");
    app.key("space-> ");
    assert_eq!(scala.events(), []);
    app.click(FIELD, Modifiers::none());
    assert!(matches!(scala.events()[..], [Event::Click { .. }]));
    app.end();
}

#[test]
fn unfinished_text_of_the_ime_shows_and_reaches_scala() {
    let (scala, app) = field_app(&[]);
    app.type_text("a");
    for text in ["ㅎ", "하", "한"] {
        assert!(app.compose(text));
        let FieldState {
            text: all, marked, ..
        } = state(&scala);
        assert_eq!((all, marked), (format!("a{text}"), text.to_owned()));
    }
    app.commit("한");
    app.compose("ㄱ");
    app.commit("글");
    assert_eq!(
        scala.events(),
        [
            changed(1, "a"),
            changed(2, "aㅎ"),
            changed(3, "a하"),
            changed(4, "a한"),
            changed(5, "a한ㄱ"),
            changed(6, "a한글"),
        ]
    );
    assert_eq!(state(&scala).marked, "");
    assert_eq!(scala.shim.drawn_texts(), ["a한글"]);
    app.end();
}

#[test]
fn the_ime_gets_all_keys_while_its_text_is_not_finished() {
    let (scala, app) = field_app(&[listen_to(1, &[EventKind::KeyDown])]);
    app.type_text("a");
    app.compose("하");
    scala.forget();
    for key in ["enter", "backspace", "left", "cmd-a", "escape"] {
        app.key(key);
    }
    assert_eq!(scala.events(), []);
    assert_eq!(shown(&scala), "a하|");
    app.end();
}

/// Scala answers each change with a text that is not the one of the field.
fn upper_case(event: &Event) -> Vec<Command> {
    match event {
        Event::TextChanged {
            node,
            revision,
            text,
        } => vec![set_text(
            node.0,
            revision.0,
            TextUpdate::Correct,
            &text.to_uppercase().replace('하', "x"),
        )],
        _ => vec![],
    }
}

#[test]
fn the_model_can_change_the_text_and_the_ime_finishes_first() {
    let (scala, app) = field_app_with(&[], upper_case);
    app.type_text("ab");
    app.key("left");
    app.type_text("c");
    assert_eq!(shown(&scala), "AC|B");
    assert_eq!(scala.shim.drawn_texts(), ["ACB"]);

    app.compose("하");
    assert_eq!(shown(&scala), "AC하|B", "the answer waits");
    app.commit("하");
    assert_eq!(shown(&scala), "ACx|B");
    // The typing and the text of the IME directly after it are one step.
    app.key("cmd-z");
    assert_eq!(shown(&scala), "A|B");
    app.end();
}

#[test]
fn a_click_anywhere_finishes_the_ime() {
    let (scala, app) = field_app_with(&[], upper_case);
    app.compose("하");
    app.click_at(50.0, 60.0);
    assert_eq!(state(&scala).marked, "");
    assert_eq!(shown(&scala), "x|");
    assert_eq!(scala.shim.drawn_focus(), Some(NodeId(3)));

    // So does a command that takes the focus away.
    send(&scala, &app, &[focus(2)]);
    app.compose("하");
    send(&scala, &app, &[focus(3)]);
    assert_eq!(state(&scala).marked, "");
    assert!(!app.compose("하"), "no field has the focus");
    app.end();
}

/// The focus stays, so only the click ends the text of the IME. The next text goes to the new place.
#[test]
fn a_click_in_the_field_finishes_the_ime_and_moves_the_cursor() {
    let (scala, app) = field_app(&[]);
    app.type_text("ab");
    app.compose("하");
    app.click_at(1.0, 10.0);
    assert_eq!(state(&scala).marked, "");
    assert_eq!(shown(&scala), "|ab하");
    app.compose("나");
    assert_eq!(state(&scala).marked, "나");
    assert_eq!(shown(&scala), "나|ab하");
    app.end();
}

/// An `update` that removes each single letter `ㅎ`.
fn no_single_letter(event: &Event) -> Vec<Command> {
    match event {
        Event::TextChanged {
            node,
            revision,
            text,
        } if text.contains('ㅎ') => vec![set_text(
            node.0,
            revision.0,
            TextUpdate::Correct,
            &text.replace('ㅎ', ""),
        )],
        _ => vec![],
    }
}

/// The calls are from a log of macOS with its Korean input source. They mark no text.
#[test]
fn a_korean_syllable_with_no_mark_forms_while_the_model_changes_the_text() {
    let (scala, app) = field_app_with(&[], no_single_letter);
    app.insert_text("?", None);
    assert_eq!(state(&scala).marked, "");
    app.insert_text("ㅎ", None);
    assert_eq!(
        (shown(&scala).as_str(), state(&scala).marked.as_str()),
        ("?ㅎ|", "ㅎ")
    );
    for text in ["하", "한", "한"] {
        app.insert_text(text, Some(1..2));
        assert_eq!(state(&scala).marked, text);
    }
    app.insert_text("ㄱ", None);
    app.insert_text("그", Some(2..3));
    app.insert_text("글", Some(2..3));
    assert_eq!(
        (shown(&scala).as_str(), state(&scala).marked.as_str()),
        ("?한글|", "글")
    );
    // macOS never learns about the mark of the shim.
    app.with_input(|input, window, cx| assert_eq!(input.marked_text_range(window, cx), None));
    app.end();
}

#[test]
fn the_text_of_the_model_shows_when_a_korean_syllable_with_no_mark_is_finished() {
    let finish: [(&str, Act); 5] = [
        ("|", |app| app.key("enter")),
        ("|", |app| app.click_at(50.0, 60.0)),
        ("|", |app| app.click_at(1.0, 10.0)),
        ("ㅎ|", |app| assert!(app.insert_text("ㅎ", None))),
        ("ㅎ|", |app| assert!(app.compose("ㅎ"))),
    ];
    for (at, (expected, act)) in finish.into_iter().enumerate() {
        let (scala, app) = field_app_with(&[], no_single_letter);
        app.insert_text("ㅎ", None);
        assert_eq!(shown(&scala), "ㅎ|");
        act(&app);
        assert_eq!(shown(&scala), expected, "case {at}");
        app.end();
    }
}

/// No command and no change of a person asks for a new frame here.
#[test]
fn the_window_shows_the_text_of_the_model_after_a_key_or_a_click_ends_a_syllable() {
    let finish: [Act; 2] = [
        |app| app.key_down("escape", false),
        |app| {
            app.button_down(300.0, 300.0, MouseButton::Right);
        },
    ];
    for (at, act) in finish.into_iter().enumerate() {
        let (scala, app) = field_app_with(&[], no_single_letter);
        app.insert_text("?", None);
        app.insert_text("ㅎ", None);
        assert_eq!(scala.shim.drawn_texts(), ["?ㅎ"]);
        act(&app);
        assert_eq!(state(&scala).text, "?", "case {at}");
        assert_eq!(scala.shim.drawn_texts(), ["?"], "case {at}");
        app.end();
    }
}

/// The last letter needs no other key, and no letter is lost.
#[test]
fn single_korean_letters_stay_as_a_person_typed_them() {
    let finish: [Act; 3] = [
        |app| app.key("enter"),
        |app| app.click_at(50.0, 60.0),
        |app| app.key("escape"),
    ];
    for text in ["ㅎㅎㅎ", "ㅋㅋ", "ㅠㅡㅠ"] {
        for act in finish {
            let (scala, app) = field_app(&[]);
            let mut typed = String::new();
            for letter in text.chars() {
                app.insert_text(&letter.to_string(), None);
                typed.push(letter);
                assert_eq!(state(&scala).text, typed);
                assert_eq!(state(&scala).marked, letter.to_string());
            }
            let count = text.chars().count() as u64;
            assert_eq!(scala.events().last(), Some(&changed(count, text)));
            act(&app);
            assert_eq!(shown(&scala), format!("{text}|"));
            assert_eq!(state(&scala).marked, "");
            assert_eq!(scala.shim.drawn_texts()[0], text);
            app.end();
        }
    }
}

#[test]
fn a_korean_syllable_that_a_person_did_not_type_letter_by_letter_is_finished() {
    let (scala, app) = field_app(&[]);
    // The IME finished a marked text, a paste, and a text with more than one syllable.
    app.compose("하");
    app.commit("하");
    assert_eq!(state(&scala).marked, "");
    app.set_clipboard("글");
    app.key("cmd-v");
    assert_eq!(state(&scala).marked, "");
    app.insert_text("한글", None);
    assert_eq!(
        (shown(&scala).as_str(), state(&scala).marked.as_str()),
        ("하글한글|", "")
    );
    app.end();
}

#[test]
fn undo_takes_a_korean_word_with_no_mark_as_one_step_and_a_paste_as_another() {
    let (scala, app) = field_app(&[]);
    app.insert_text("ㅎ", None);
    app.insert_text("하", Some(0..1));
    app.insert_text("ㄱ", None);
    app.set_clipboard("X");
    app.key("cmd-v");
    assert_eq!(shown(&scala), "하ㄱX|");
    app.key("cmd-z");
    assert_eq!(shown(&scala), "하ㄱ|");
    app.key("cmd-z");
    assert_eq!(shown(&scala), "|");
    app.end();
}

/// Scala is slow, so its answers come after more characters. The shim sends each answer late here.
#[test]
fn fast_typing_loses_no_character_when_scala_is_slow() {
    let (scala, app) = field_app(&[]);
    let typed = "The quick brown fox";
    let mut answers = Vec::new();
    for character in typed.chars() {
        app.type_text(&character.to_string());
        if let Some(event) = scala.events().last() {
            answers.extend(upper_case(event));
        }
        // The answer to the change before the last 3 ones.
        if answers.len() > 3 {
            let late = answers.remove(0);
            send(&scala, &app, &[late]);
        }
    }
    assert_eq!(state(&scala).text, typed);
    assert_eq!(scala.events().len(), typed.len());
    for answer in answers {
        send(&scala, &app, &[answer]);
    }
    assert_eq!(shown(&scala), "THE QUICK BROWN FOX|");
    app.end();
}

#[test]
fn a_new_text_of_the_model_replaces_the_field_and_cannot_be_undone() {
    let (scala, app) = field_app(&[]);
    app.type_text("one");
    send(&scala, &app, &[set_text(2, 3, TextUpdate::Replace, "")]);
    app.key("cmd-z");
    assert_eq!(shown(&scala), "|");
    app.type_text("two");
    assert_eq!(scala.events().last(), Some(&changed(6, "two")));
    app.end();
}

#[test]
fn the_field_keeps_its_cursor_its_selection_and_undo_when_the_tree_changes() {
    let (scala, app) = field_app(&[]);
    app.type_text("one two");
    app.key("alt-shift-left");
    assert_eq!(shown(&scala), "one |two[");

    let changes = [
        vec![create(9, NodeKind::Div), insert(1, 0, 9)],
        vec![Command::MoveChild {
            parent: NodeId(1),
            from: ChildIndex::new(1).expect("valid"),
            to: ChildIndex::new(2).expect("valid"),
        }],
        vec![listen(1)],
        vec![
            Command::RemoveChild {
                parent: NodeId(1),
                child: NodeId(9),
            },
            Command::RemoveNode { id: NodeId(9) },
        ],
    ];
    for commands in changes {
        send(&scala, &app, &commands);
        assert_eq!(shown(&scala), "one |two[", "{commands:?}");
        assert_eq!(scala.shim.drawn_focus(), Some(FIELD));
    }
    app.type_text("x");
    assert_eq!(shown(&scala), "one x|");
    app.key("cmd-z");
    assert_eq!(shown(&scala), "one |two[");
    app.end();
}

/// Where the window shows the characters of the field from `start` to `end`.
fn place(app: &TestApp, start: usize, end: usize) -> (f32, f32) {
    let mut found = None;
    app.with_input(|input, window, cx| {
        found = input.bounds_for_range(start..end, window, cx);
    });
    let bounds = found.expect("the field is drawn");
    (bounds.left().into(), bounds.right().into())
}

#[test]
fn the_mouse_sets_the_cursor_and_selects() {
    let (scala, app) = field_app(&[]);
    app.type_text("one two");
    let x = |at| place(&app, at, at).0 + 0.5;
    let y = 10.0;
    app.click_at(x(1), y);
    assert_eq!(shown(&scala), "o|ne two");

    app.button_down(x(5), y, MouseButton::Left);
    app.move_with(x(2), y, Some(MouseButton::Left));
    assert_eq!(shown(&scala), "on|e t[wo");
    // The mouse leaves the field, and then the window.
    app.move_with(290.0, 150.0, Some(MouseButton::Left));
    assert_eq!(shown(&scala), "one t[wo|");
    app.button_up(290.0, 150.0, MouseButton::Left);
    app.move_with(x(1), y, None);
    assert_eq!(shown(&scala), "one t[wo|", "the button is up");
    app.move_with(x(1), y, Some(MouseButton::Left));
    assert_eq!(shown(&scala), "one t[wo|", "it went down somewhere else");
    app.end();
}

#[test]
fn two_clicks_select_a_word_and_three_select_all() {
    let (scala, app) = field_app(&[]);
    app.type_text("one two");
    let x = place(&app, 5, 5).0;
    for (count, expected) in [(2, "one [two|"), (3, "[one two|"), (1, "one t|wo")] {
        app.press_times(x, 10.0, count);
        assert_eq!(shown(&scala), expected, "{count}");
    }
    app.end();
}

#[test]
fn a_long_text_scrolls_so_that_the_cursor_shows() {
    let (_scala, app) = field_app(&[]);
    let text = "a long text that does not fit into the field";
    app.type_text(text);
    let (left, _, width, _) = app.bounds(FIELD).expect("the field shows");
    let shows = |at: usize| {
        let x = place(&app, at, at).0;
        x >= left && x <= left + width
    };
    assert!(shows(text.len()) && !shows(0));
    app.key("home");
    assert!(shows(0) && !shows(text.len()));
    app.end();
}

#[test]
fn copy_cut_and_paste_use_the_clipboard_of_the_platform() {
    let (scala, app) = field_app(&[]);
    app.type_text("one two");
    app.key("cmd-c");
    assert_eq!(app.clipboard(), None, "nothing is selected");
    app.key("alt-shift-left");
    app.key("cmd-c");
    assert_eq!(
        (app.clipboard().as_deref(), shown(&scala).as_str()),
        (Some("two"), "one |two[")
    );
    app.key("shift-left");
    app.key("cmd-x");
    assert_eq!(
        (app.clipboard().as_deref(), shown(&scala).as_str()),
        (Some(" two"), "one|")
    );

    app.set_clipboard("1\r\n2\n3");
    app.key("cmd-v");
    assert_eq!(shown(&scala), "one1 2 3|");
    app.key("cmd-z");
    assert_eq!(shown(&scala), "one|");
    app.end();
}

#[test]
fn scala_reads_and_writes_the_clipboard() {
    use crate::protocol::ClipboardResult;

    let (scala, app) = field_app(&[]);
    let read = |request| Command::ReadClipboard {
        request: RequestId(request),
    };
    let write = Command::WriteClipboard {
        text: "é\n한글".to_owned(),
    };
    send(&scala, &app, &[read(1)]);
    send(&scala, &app, &[write, read(2)]);
    let answer = |request, result| Event::ClipboardRead {
        request: RequestId(request),
        result,
    };
    let text = "é\n한글".to_owned();
    assert_eq!(
        scala.events(),
        [
            answer(1, ClipboardResult::NoText),
            answer(2, ClipboardResult::Text { text }),
        ]
    );
    app.end();
}

#[test]
fn the_field_forgets_a_removed_node_and_two_fields_do_not_mix() {
    let mut commands = field(4);
    commands.push(insert(1, 2, 4));
    let (scala, app) = field_app(&commands);
    app.type_text("a");
    app.key("tab");
    app.key("tab");
    assert_eq!(scala.shim.drawn_focus(), Some(NodeId(4)));
    app.type_text("b");
    let text = |id| scala.shim.field_state(NodeId(id)).map(|state| state.text);
    assert_eq!(
        (text(2), text(4)),
        (Some("a".to_owned()), Some("b".to_owned()))
    );

    let remove = [
        Command::RemoveChild {
            parent: NodeId(1),
            child: NodeId(4),
        },
        Command::RemoveNode { id: NodeId(4) },
    ];
    send(&scala, &app, &remove);
    assert_eq!(text(4), None);
    assert_eq!(scala.shim.drawn_focus(), None);
    app.end();
}

#[test]
fn a_line_break_of_the_model_shows_as_a_space_and_stays_in_the_text() {
    let (scala, app) = field_app(&[set_text(2, 0, TextUpdate::Replace, "a\r\nb")]);
    assert_eq!(scala.shim.drawn_texts(), ["a  b"]);
    assert_eq!(state(&scala).text, "a\r\nb");
    app.end();
}
