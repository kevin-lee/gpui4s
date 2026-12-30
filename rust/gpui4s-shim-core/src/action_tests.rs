//! The key bindings in a test window: which node handles a key, and that a text field and the Input
//! Method Editor (IME) keep their keys.

use super::*;
use crate::protocol::{Focusability, KeyBinding, Modifiers as Keys, Shortcut};

const FIELD: u64 = 3;
const NO_KEYS: Keys = Keys {
    control: false,
    alt: false,
    shift: false,
    platform: false,
    function: false,
};

fn handle(id: u64, actions: &[&str]) -> Command {
    Command::SetActions {
        id: NodeId(id),
        actions: actions.iter().map(|&action| action.to_owned()).collect(),
    }
}

fn binding(key: &str, modifiers: Keys, secondary: bool, action: &str) -> KeyBinding {
    KeyBinding {
        shortcut: Shortcut {
            key: key.to_owned(),
            modifiers,
            secondary,
        },
        action: action.to_owned(),
    }
}

/// The key with the Command key on macOS, and with the Control key on other platforms.
fn secondary(key: &str, action: &str) -> KeyBinding {
    binding(key, NO_KEYS, true, action)
}

fn plain(key: &str, action: &str) -> KeyBinding {
    binding(key, NO_KEYS, false, action)
}

fn bind(bindings: Vec<KeyBinding>) -> Command {
    Command::SetKeyBindings { bindings }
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

fn called(node: u64, action: &str) -> Event {
    Event::ActionCalled {
        node: NodeId(node),
        action: action.to_owned(),
    }
}

/// The window 1 shows 1 with the box 2, which has the text field 3, and with the box 4.
fn action_app(commands: Vec<Command>) -> (Scala, TestApp) {
    let mut config = vec![
        create(1, NodeKind::Div),
        create(2, NodeKind::Div),
        create(FIELD, NodeKind::TextField),
        create(4, NodeKind::Div),
        insert(1, 0, 2),
        insert(2, 0, FIELD),
        insert(1, 1, 4),
        tab_stop(2),
        tab_stop(FIELD),
        tab_stop(4),
        style(FIELD, vec![StyleProperty::Width(length(100.0))]),
        style(4, vec![StyleProperty::Height(length(20.0))]),
    ];
    config.extend(commands);
    config.push(open(1, 1));
    let scala = Scala::new(&config, no_reaction);
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    (scala, app)
}

/// The same with the focus on a node. The window must be open for it.
fn focused_app(node: u64, commands: Vec<Command>) -> (Scala, TestApp) {
    let (scala, app) = action_app(commands);
    send(&scala, &app, &[focus(node)]);
    (scala, app)
}

/// The events of a key, without the ones of the focus.
fn events_of(scala: &Scala, app: &TestApp, key: &str) -> Vec<Event> {
    scala.forget();
    app.key(key);
    scala.events()
}

#[test]
fn the_handler_nearest_to_the_focus_wins_and_the_root_works_with_no_focus() {
    let (scala, app) = action_app(vec![
        handle(1, &["open", "save"]),
        handle(2, &["save"]),
        handle(4, &["close"]),
        bind(vec![
            secondary("s", "save"),
            secondary("o", "open"),
            secondary("w", "close"),
        ]),
    ]);
    // With no focus, only the root of the window handles actions.
    assert_eq!(events_of(&scala, &app, "cmd-s"), [called(1, "save")]);
    assert_eq!(events_of(&scala, &app, "cmd-w"), []);

    send(&scala, &app, &[focus(FIELD)]);
    assert_eq!(events_of(&scala, &app, "cmd-s"), [called(2, "save")]);
    assert_eq!(events_of(&scala, &app, "cmd-o"), [called(1, "open")]);
    assert_eq!(events_of(&scala, &app, "cmd-w"), []);

    send(&scala, &app, &[focus(4)]);
    assert_eq!(events_of(&scala, &app, "cmd-s"), [called(1, "save")]);
    assert_eq!(events_of(&scala, &app, "cmd-w"), [called(4, "close")]);
    app.end();
}

#[test]
fn a_key_needs_exactly_its_modifiers() {
    let shift = Keys {
        shift: true,
        ..NO_KEYS
    };
    let control = Keys {
        control: true,
        ..NO_KEYS
    };
    let (scala, app) = action_app(vec![
        handle(1, &["plain", "shift", "secondary", "control", "question"]),
        bind(vec![
            plain("n", "plain"),
            binding("n", shift, false, "shift"),
            secondary("n", "secondary"),
            binding("n", control, false, "control"),
            plain("?", "question"),
        ]),
    ]);
    for (key, action) in [
        ("n", Some("plain")),
        ("shift-n", Some("shift")),
        ("cmd-n", Some("secondary")),
        ("ctrl-n", Some("control")),
        ("alt-n", None),
        ("cmd-shift-n", None),
        ("m", None),
        ("?", Some("question")),
    ] {
        let expected: Vec<Event> = action.map(|action| called(1, action)).into_iter().collect();
        assert_eq!(events_of(&scala, &app, key), expected, "{key}");
    }
    app.end();
}

#[test]
fn the_first_binding_decides_and_one_action_can_have_many_keys() {
    let (scala, app) = action_app(vec![
        handle(1, &["a", "b"]),
        handle(4, &["b"]),
        bind(vec![
            secondary("k", "unhandled"),
            secondary("k", "a"),
            secondary("k", "b"),
            plain("f1", "a"),
        ]),
    ]);
    assert_eq!(events_of(&scala, &app, "cmd-k"), [called(1, "a")]);
    assert_eq!(events_of(&scala, &app, "f1"), [called(1, "a")]);
    // The nearest handler comes before the order of the bindings.
    send(&scala, &app, &[focus(4)]);
    assert_eq!(events_of(&scala, &app, "cmd-k"), [called(4, "b")]);

    // New bindings replace the old ones.
    send(&scala, &app, &[bind(vec![secondary("j", "a")])]);
    assert_eq!(events_of(&scala, &app, "cmd-k"), []);
    assert_eq!(events_of(&scala, &app, "cmd-j"), [called(1, "a")]);
    send(&scala, &app, &[handle(1, &[])]);
    assert_eq!(events_of(&scala, &app, "cmd-j"), []);
    app.end();
}

#[test]
fn no_node_gets_the_key_of_an_action() {
    let keys = &[EventKind::KeyDown, EventKind::Click];
    let (scala, app) = focused_app(
        4,
        vec![listen_to(1, keys), listen_to(4, keys), handle(1, &["go"])],
    );
    let is_other = |event: &Event| !matches!(event, Event::ActionCalled { .. });
    assert!(events_of(&scala, &app, "enter").iter().all(is_other));
    assert!(!scala.events().is_empty());

    send(&scala, &app, &[bind(vec![plain("enter", "go")])]);
    assert_eq!(events_of(&scala, &app, "enter"), [called(1, "go")]);
    app.end();
}

#[test]
fn a_text_field_keeps_each_key_that_it_uses() {
    let used = [
        "n",
        "?",
        "1",
        "left",
        "up",
        "home",
        "backspace",
        "delete",
        "ㅎ",
        "한",
    ];
    let commands = ["a", "c", "x", "v", "z"];
    let mut bindings: Vec<KeyBinding> = (used.iter())
        .chain(&["space"])
        .map(|key| plain(key, "go"))
        .collect();
    bindings.extend(commands.iter().map(|key| secondary(key, "go")));
    bindings.extend([
        plain("enter", "go"),
        plain("escape", "go"),
        secondary("k", "go"),
    ]);
    let (scala, app) = focused_app(FIELD, vec![handle(1, &["go"]), bind(bindings)]);
    let calls = |scala: &Scala| {
        (scala.events().iter())
            .filter(|event| matches!(event, Event::ActionCalled { .. }))
            .count()
    };
    for key in used {
        scala.forget();
        app.key(key);
        assert_eq!(calls(&scala), 0, "{key}");
    }
    // A real key has its text too.
    scala.forget();
    app.type_text("n 한");
    assert_eq!(calls(&scala), 0);
    for key in commands {
        scala.forget();
        app.key(&format!("cmd-{key}"));
        assert_eq!(calls(&scala), 0, "cmd-{key}");
    }
    // The field does not use these keys.
    for key in ["enter", "escape", "cmd-k"] {
        assert_eq!(events_of(&scala, &app, key), [called(1, "go")], "{key}");
    }
    // Without the focus in a field, all of them call the action.
    send(&scala, &app, &[focus(4)]);
    for key in used {
        assert_eq!(events_of(&scala, &app, key), [called(1, "go")], "{key}");
    }
    app.end();
}

#[test]
fn the_ime_keeps_all_keys_while_its_text_is_marked() {
    let (scala, app) = focused_app(
        FIELD,
        vec![
            handle(1, &["go"]),
            bind(vec![
                plain("enter", "go"),
                plain("escape", "go"),
                secondary("k", "go"),
            ]),
        ],
    );
    assert!(app.compose("하"));
    for key in ["enter", "escape", "cmd-k"] {
        assert_eq!(events_of(&scala, &app, key), [], "{key}");
    }
    assert!(app.commit("한"));
    for key in ["enter", "escape", "cmd-k"] {
        assert_eq!(events_of(&scala, &app, key), [called(1, "go")], "{key}");
    }
    app.end();
}

/// macOS types a Korean syllable with no mark. The calls are the ones of its Korean input source.
#[test]
fn an_action_ends_a_korean_syllable_with_no_mark_and_keeps_its_text() {
    let (scala, app) = focused_app(
        FIELD,
        vec![
            handle(1, &["go"]),
            bind(vec![
                secondary("k", "go"),
                plain("ㅎ", "go"),
                plain("한", "go"),
            ]),
        ],
    );
    let field = || {
        scala
            .shim
            .field_state(NodeId(FIELD))
            .expect("the field exists")
    };
    assert!(app.insert_text("ㅎ", None));
    assert!(app.insert_text("하", Some(0..1)));
    assert!(app.insert_text("한", Some(0..1)));
    assert_eq!(
        (field().text.as_str(), field().marked.as_str()),
        ("한", "한")
    );

    assert_eq!(events_of(&scala, &app, "cmd-k"), [called(1, "go")]);
    assert_eq!((field().text.as_str(), field().marked.as_str()), ("한", ""));
    assert!(app.insert_text("ㄱ", None));
    assert_eq!(field().text, "한ㄱ");
    app.end();
}

#[test]
fn no_action_runs_behind_a_question_and_tab_is_for_the_focus() {
    let question = Command::SetCloseQuestion {
        question: crate::protocol::CloseQuestion {
            message: "message".to_owned(),
            detail: "detail".to_owned(),
            wait_label: "wait".to_owned(),
            quit_label: "quit".to_owned(),
        },
    };
    let (scala, app) = action_app(vec![
        handle(1, &["go"]),
        bind(vec![secondary("k", "go"), plain("tab", "go")]),
        question,
    ]);
    assert_eq!(events_of(&scala, &app, "tab"), []);
    assert_eq!(scala.shim.drawn_focus(), Some(NodeId(2)));

    app.draw_questions_in_the_window();
    send(&scala, &app, &[Command::AskBeforeQuit]);
    assert!(app.draws_a_question());
    assert_eq!(events_of(&scala, &app, "cmd-k"), []);
    app.end();
}
