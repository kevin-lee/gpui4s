//! The menus of the platform in a test window: which items show, what they do, and that a text field and the
//! Input Method Editor (IME) keep their keys. The test platform has no menu bar, so
//! [`TestApp::key_with_menus`] and [`TestApp::click_menu`] do what AppKit does.

use super::*;
use crate::protocol::{
    Focusability, KeyBinding, Menu, MenuItem, MenuMark, Modifiers as Keys, Shortcut,
};

const FIELD: u64 = 3;

fn handle(id: u64, actions: &[&str]) -> Command {
    Command::SetActions {
        id: NodeId(id),
        actions: actions.iter().map(|&action| action.to_owned()).collect(),
    }
}

/// A key with the Command key.
fn secondary(key: &str, action: &str) -> KeyBinding {
    KeyBinding {
        shortcut: Shortcut {
            key: key.to_owned(),
            modifiers: Keys::default(),
            secondary: true,
        },
        action: action.to_owned(),
    }
}

fn plain(key: &str, action: &str) -> KeyBinding {
    let mut binding = secondary(key, action);
    binding.shortcut.secondary = false;
    binding
}

fn call(label: &str, action: &str) -> MenuItem {
    MenuItem::Call {
        label: label.to_owned(),
        action: action.to_owned(),
        mark: MenuMark::Unchecked,
    }
}

fn standard(label: &str, command: MenuCommand) -> MenuItem {
    MenuItem::Standard {
        label: label.to_owned(),
        command,
    }
}

fn menu(title: &str, items: Vec<MenuItem>) -> Menu {
    Menu {
        title: title.to_owned(),
        items,
    }
}

fn edit() -> Menu {
    menu(
        "Edit",
        vec![
            standard("Undo", MenuCommand::Undo),
            standard("Redo", MenuCommand::Redo),
            MenuItem::Separator,
            standard("Cut", MenuCommand::Cut),
            standard("Copy", MenuCommand::Copy),
            standard("Paste", MenuCommand::Paste),
            standard("Select All", MenuCommand::SelectAll),
        ],
    )
}

fn set_menus(menus: Vec<Menu>) -> Command {
    Command::SetMenus { menus }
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
fn menu_app(commands: Vec<Command>) -> (Scala, TestApp) {
    let mut config = vec![
        create(1, NodeKind::Div),
        create(2, NodeKind::Div),
        create(FIELD, NodeKind::TextField),
        create(4, NodeKind::Div),
        insert(1, 0, 2),
        insert(2, 0, FIELD),
        insert(1, 1, 4),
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

/// The events of `act`, without the ones of the focus.
fn events_of(scala: &Scala, act: impl FnOnce()) -> Vec<Event> {
    scala.forget();
    act();
    (scala.events().into_iter())
        .filter(|event| !matches!(event, Event::Focus { .. } | Event::Blur { .. }))
        .collect()
}

fn field_text(scala: &Scala) -> (String, String) {
    let field = scala
        .shim
        .field_state(NodeId(FIELD))
        .expect("the field is there");
    (field.text, field.marked)
}

#[test]
fn an_item_shows_the_keys_of_its_action_and_is_gray_when_no_element_handles_it() {
    let checked = MenuItem::Call {
        label: "Wrap".to_owned(),
        action: "wrap".to_owned(),
        mark: MenuMark::Checked,
    };
    let recent = MenuItem::Submenu {
        menu: menu("최근", vec![call("a.txt", "recent")]),
    };
    let (_scala, app) = menu_app(vec![
        handle(1, &["save", "wrap", "find", "help"]),
        bind(vec![
            secondary("s", "save"),
            secondary("d", "save"),
            // A key that types text would go to the menu before the field.
            plain("w", "wrap"),
            plain("f5", "find"),
            secondary("no such key", "help"),
        ]),
        set_menus(vec![menu(
            "파일",
            vec![
                call("Save", "save"),
                MenuItem::Separator,
                checked,
                call("Find", "find"),
                call("Help", "help"),
                call("Close", "close"),
                recent,
            ],
        )]),
    ]);

    let expected = [
        "파일 > Save [cmd-s]",
        "파일 > Wrap (checked)",
        "파일 > Find [f5]",
        "파일 > Help",
        "파일 > Close (gray)",
        "파일 > 최근 > a.txt (gray)",
    ];
    assert_eq!(app.menu_lines(), expected);
    app.end();
}

#[test]
fn the_menus_follow_the_focus_the_tree_the_keys_and_the_new_menus() {
    let file = |label: &str| set_menus(vec![menu("File", vec![call(label, "save")])]);
    let (scala, app) = menu_app(vec![
        handle(2, &["save"]),
        bind(vec![secondary("s", "save")]),
        file("Save"),
    ]);
    // The root does not handle it, and nothing has the focus.
    assert_eq!(app.menu_lines(), ["File > Save [cmd-s] (gray)"]);

    send(&scala, &app, &[focus(FIELD)]);
    assert_eq!(app.menu_lines(), ["File > Save [cmd-s]"]);
    send(&scala, &app, &[focus(4)]);
    assert_eq!(app.menu_lines(), ["File > Save [cmd-s] (gray)"]);
    send(&scala, &app, &[handle(4, &["save"])]);
    assert_eq!(app.menu_lines(), ["File > Save [cmd-s]"]);

    send(&scala, &app, &[bind(vec![secondary("k", "save")])]);
    assert_eq!(app.menu_lines(), ["File > Save [cmd-k]"]);
    send(&scala, &app, &[file("저장")]);
    assert_eq!(app.menu_lines(), ["File > 저장 [cmd-k]"]);
    send(&scala, &app, &[set_menus(Vec::new())]);
    assert!(app.menu_lines().is_empty());
    app.end();
}

#[test]
fn an_item_calls_the_action_of_the_element_nearest_to_the_focus() {
    let (scala, app) = menu_app(vec![
        handle(1, &["save"]),
        handle(2, &["save"]),
        set_menus(vec![menu(
            "File",
            vec![call("Save", "save"), call("No", "no")],
        )]),
    ]);
    let click = |path: &str| {
        events_of(&scala, || {
            app.click_menu(path);
        })
    };

    assert_eq!(click("File > Save"), [called(1, "save")]);
    send(&scala, &app, &[focus(FIELD)]);
    assert_eq!(click("File > Save"), [called(2, "save")]);
    assert_eq!(click("File > No"), []);
    // Without an active window, the item is for the first one.
    app.deactivate();
    assert_eq!(click("File > Save").last(), Some(&called(2, "save")));
    app.end();
}

/// A menu with the keys Command+D, and with a Command+C of the app.
fn focused_field_app() -> (Scala, TestApp) {
    let (scala, app) = menu_app(vec![
        handle(1, &["delete", "copy"]),
        bind(vec![secondary("d", "delete"), secondary("c", "copy")]),
        set_menus(vec![
            menu("Row", vec![call("Delete", "delete"), call("Copy", "copy")]),
            edit(),
        ]),
    ]);
    send(&scala, &app, &[focus(FIELD)]);
    (scala, app)
}

#[test]
fn a_key_of_an_item_calls_the_action_one_time() {
    let (scala, app) = focused_field_app();
    let events = events_of(&scala, || {
        // The window uses the key, so macOS does not give it to the menu.
        assert_eq!(app.key_with_menus("cmd-d"), None);
    });
    assert_eq!(events, [called(1, "delete")]);
    app.end();
}

#[test]
fn a_menu_key_does_nothing_while_korean_text_has_a_mark() {
    let (scala, app) = focused_field_app();
    app.compose("한");
    let events = events_of(&scala, || {
        // macOS gives the key to the menu, because the window does not use it.
        assert_eq!(app.key_with_menus("cmd-d"), Some("Row > Delete".to_owned()));
        assert_eq!(
            app.key_with_menus("cmd-a"),
            Some("Edit > Select All".to_owned())
        );
    });
    assert_eq!(events, []);
    assert_eq!(field_text(&scala), ("한".to_owned(), "한".to_owned()));

    // The next key works after the IME is done.
    app.commit("한");
    let events = events_of(&scala, || {
        app.key_with_menus("cmd-d");
    });
    assert_eq!(events, [called(1, "delete")]);
    assert_eq!(field_text(&scala), ("한".to_owned(), String::new()));
    app.end();
}

#[test]
fn a_menu_key_finishes_a_korean_syllable_with_no_mark_and_works_at_once() {
    let (scala, app) = focused_field_app();
    app.insert_text("ㅎ", None);
    app.insert_text("하", Some(0..1));
    assert_eq!(field_text(&scala), ("하".to_owned(), "하".to_owned()));

    let events = events_of(&scala, || {
        app.key_with_menus("cmd-d");
    });
    assert_eq!(events, [called(1, "delete")]);
    assert_eq!(field_text(&scala), ("하".to_owned(), String::new()));
    app.insert_text("ㅎ", None);
    assert_eq!(field_text(&scala).0, "하ㅎ");
    app.end();
}

#[test]
fn a_click_on_an_item_finishes_the_korean_text_and_calls_the_action() {
    let (scala, app) = focused_field_app();
    app.compose("한");
    let events = events_of(&scala, || assert!(app.click_menu("Row > Delete")));
    assert_eq!(events, [called(1, "delete")]);
    assert_eq!(field_text(&scala), ("한".to_owned(), String::new()));
    app.end();
}

#[test]
fn a_text_field_keeps_its_keys_also_when_an_item_has_them() {
    let (scala, app) = focused_field_app();
    app.type_text("abc");
    let events = events_of(&scala, || {
        assert_eq!(app.key_with_menus("cmd-a"), None);
        assert_eq!(app.key_with_menus("cmd-c"), None);
        for key in ["d", "left", "backspace", "space"] {
            assert_eq!(app.key_with_menus(key), None, "{key}");
        }
    });
    let actions = events
        .iter()
        .filter(|event| matches!(event, Event::ActionCalled { .. }));
    assert_eq!(actions.count(), 0);
    assert_eq!(app.clipboard().as_deref(), Some("abc"));
    app.end();
}

#[test]
fn the_edit_menu_changes_the_field_with_the_focus() {
    let (scala, app) = focused_field_app();
    app.type_text("abc");
    for item in ["Select All", "Cut", "Paste", "Paste"] {
        assert!(app.click_menu(&format!("Edit > {item}")), "{item}");
    }
    assert_eq!(field_text(&scala).0, "abcabc");
    assert!(app.click_menu("Edit > Undo"));
    assert_eq!(field_text(&scala).0, "abc");
    assert!(app.click_menu("Edit > Redo"));
    assert_eq!(field_text(&scala).0, "abcabc");

    app.set_clipboard("");
    app.click_menu("Edit > Select All");
    app.click_menu("Edit > Copy");
    assert_eq!(app.clipboard().as_deref(), Some("abcabc"));

    // A file dialog has the keyboard. GPUI sends its Undo to the app.
    app.deactivate();
    app.click_menu("Edit > Undo");
    assert_eq!(field_text(&scala).0, "abcabc");
    app.activate();
    // With no field, the items do nothing.
    send(&scala, &app, &[focus(4)]);
    assert!(app.click_menu("Edit > Cut"));
    assert_eq!(field_text(&scala).0, "abcabc");
    app.end();
}

fn quit_app(more: Vec<Command>) -> (Scala, TestApp) {
    let mut commands = vec![
        handle(1, &["save"]),
        set_menus(vec![menu(
            "App",
            vec![
                call("Save", "save"),
                standard("Quit", MenuCommand::Quit),
                standard("Close", MenuCommand::CloseWindow),
            ],
        )]),
    ];
    commands.extend(more);
    menu_app(commands)
}

#[test]
fn quit_and_close_end_the_app_and_send_window_closed() {
    for key in ["cmd-q", "cmd-w"] {
        let (scala, app) = quit_app(Vec::new());
        app.key_with_menus(key);
        assert_eq!(scala.events(), [Event::WindowClosed { id: WindowId(1) }]);
        assert_eq!(app.window_count(), 0, "{key}");
        app.end();
    }
}

#[test]
fn quit_and_close_show_the_question_and_no_item_calls_an_action_then() {
    for item in ["App > Quit", "App > Close"] {
        let (scala, app) = quit_app(vec![set_question()]);
        assert!(app.click_menu(item));
        assert!(open_question(&app).is_some(), "{item}");
        assert_eq!(app.window_count(), 1);
        // A second click opens no second question.
        app.click_menu(item);
        app.click_menu("App > Save");
        assert_eq!(scala.events(), []);

        app.answer("quit");
        assert!(open_question(&app).is_none(), "{item}");
        assert_eq!(app.window_count(), 0);
        app.end();
    }
}

#[test]
fn a_menu_key_does_nothing_while_gpui_draws_a_question() {
    let (scala, app) = quit_app(vec![set_question(), bind(vec![secondary("s", "save")])]);
    app.draw_questions_in_the_window();
    app.click_menu("App > Quit");
    assert!(app.draws_a_question());
    let events = events_of(&scala, || {
        app.key_with_menus("cmd-s");
    });
    assert_eq!(events, []);
    app.end();
}

#[test]
fn no_menus_means_no_work() {
    let (scala, app) = menu_app(vec![
        handle(1, &["save"]),
        bind(vec![secondary("s", "save")]),
    ]);
    send(&scala, &app, &[focus(FIELD)]);
    app.compose("한");
    app.key("cmd-s");
    assert!(!scala.shim.refuses_key());
    assert!(app.menu_lines().is_empty());
    app.end();
}
