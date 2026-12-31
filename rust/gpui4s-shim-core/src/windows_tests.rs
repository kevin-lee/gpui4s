//! An app with 2 windows: each one has its own focus, text, keys, popups and frames, and only the main one ends
//! the app.

use gpui::MouseButton;

use super::*;
use crate::protocol::{
    Alignment, Focusability, KeyBinding, Menu, MenuItem, MenuMark, Modifiers as Keys, Position,
    Shortcut, Side,
};

const MAIN: WindowId = WindowId(1);
const EXTRA: WindowId = WindowId(2);

/// The nodes of the main window. The extra one has the same nodes, 100 higher.
const ROOT: u64 = 1;
const TEXT: u64 = 2;
const BUTTON: u64 = 3;
const FIELD: u64 = 4;
const TARGET: u64 = 5;

const fn extra(id: u64) -> u64 {
    id + 100
}

fn size_of(id: u64, width: f32, height: f32) -> Command {
    style(
        id,
        vec![
            StyleProperty::Width(length(width)),
            StyleProperty::Height(length(height)),
        ],
    )
}

fn tab_stop(id: u64) -> Command {
    Command::SetFocusability {
        id: NodeId(id),
        focusability: Focusability::TabStop { index: 0 },
    }
}

fn focus(id: u64) -> Command {
    Command::FocusNode { id: NodeId(id) }
}

fn handle(id: u64, action: &str) -> Command {
    Command::SetActions {
        id: NodeId(id),
        actions: vec![action.to_owned()],
    }
}

fn drag_drop(id: u64, drag: Option<&str>, drops: &[&str]) -> Command {
    Command::SetDragDrop {
        id: NodeId(id),
        drag: drag.map(str::to_owned),
        drops: drops.iter().map(|&kind| kind.to_owned()).collect(),
    }
}

/// From the top: a text, a button of 100 x 50, a text field, and a target of 100 x 50 for a card.
fn content(id: fn(u64) -> u64, label: &str) -> Vec<Command> {
    vec![
        create(id(ROOT), NodeKind::Div),
        size_of(id(ROOT), 300.0, 200.0),
        create(id(TEXT), NodeKind::Text),
        text(id(TEXT), label),
        create(id(BUTTON), NodeKind::Div),
        size_of(id(BUTTON), 100.0, 50.0),
        listen(id(BUTTON)),
        tab_stop(id(BUTTON)),
        drag_drop(id(BUTTON), Some("card"), &[]),
        create(id(FIELD), NodeKind::TextField),
        size_of(id(FIELD), 100.0, 20.0),
        tab_stop(id(FIELD)),
        create(id(TARGET), NodeKind::Div),
        size_of(id(TARGET), 100.0, 50.0),
        drag_drop(id(TARGET), None, &["card"]),
        insert(id(ROOT), 0, id(TEXT)),
        insert(id(ROOT), 1, id(BUTTON)),
        insert(id(ROOT), 2, id(FIELD)),
        insert(id(ROOT), 3, id(TARGET)),
    ]
}

fn config(more: Vec<Command>) -> Vec<Command> {
    let mut config = content(|id| id, "main");
    config.extend(content(extra, "extra"));
    config.extend(more);
    config.extend([open(1, ROOT), open(2, extra(ROOT))]);
    config
}

fn launch_with(more: Vec<Command>, react: Reaction) -> (Scala, TestApp) {
    let scala = Scala::new(&config(more), react);
    let app = TestApp::launch(&scala.shim);
    app.select(MAIN);
    (scala, app)
}

fn launch(more: Vec<Command>) -> (Scala, TestApp) {
    let (scala, app) = launch_with(more, no_reaction);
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

fn texts(scala: &Scala) -> (Vec<String>, Vec<String>) {
    let shim = &scala.shim;
    (shim.drawn_texts_of(MAIN), shim.drawn_texts_of(EXTRA))
}

fn requested() -> Event {
    Event::WindowCloseRequested { id: EXTRA }
}

fn close_extra(event: &Event) -> Vec<Command> {
    match event {
        Event::WindowCloseRequested { id } => vec![Command::CloseWindow { id: *id }],
        _ => vec![],
    }
}

#[test]
fn both_windows_open_with_their_content_and_the_extra_one_does_not_cover_the_main_one() {
    let (scala, app) = launch_with(vec![], no_reaction);
    let opened = |id| Event::WindowOpened { id };
    assert_eq!(scala.events()[..2], [opened(MAIN), opened(EXTRA)]);
    let (main, second) = texts(&scala);
    assert_eq!((main[0].as_str(), second[0].as_str()), ("main", "extra"));

    let (x, y, width, height) = app.place().expect("the main window is open");
    assert_eq!(app.title().as_deref(), Some("window 1"));
    app.select(EXTRA);
    assert_eq!(app.place(), Some((x + 25.0, y + 25.0, width, height)));
    assert_eq!(app.title().as_deref(), Some("window 2"));

    // A window that opens later is beside the active one.
    let more = [create(200, NodeKind::Div), open(3, 200)];
    send(&scala, &app, &more);
    app.select(WindowId(3));
    assert_eq!(app.place(), Some((x + 50.0, y + 50.0, width, height)));
    app.end();
}

#[test]
fn the_close_button_of_an_extra_window_asks_scala_and_the_window_stays_open() {
    let (scala, app) = launch(vec![set_question()]);
    app.select(EXTRA);

    let events = events_of(&scala, || assert!(!app.close_window()));

    assert_eq!(events, [requested()]);
    assert_eq!(app.window_count(), 2);
    // The question is about the end of the app.
    assert_eq!(open_question(&app), None);

    send(&scala, &app, &[Command::CloseWindow { id: EXTRA }]);
    assert_eq!(app.window_count(), 1);
    assert_eq!(scala.ends.get(), 0);
    // The app continues with the main window.
    app.select(MAIN);
    send(&scala, &app, &[text(TEXT, "alive")]);
    assert_eq!(scala.shim.drawn_texts_of(MAIN)[0], "alive");
    app.end();
}

#[test]
fn scala_can_close_an_extra_window_from_inside_its_request() {
    let (scala, app) = launch_with(vec![], close_extra);
    app.select(EXTRA);
    app.close_window();
    assert_eq!(app.window_count(), 1);
    assert_eq!(scala.ends.get(), 0);
    app.end();
}

#[test]
fn the_main_window_closes_without_a_request_and_quit_then_closes_the_others() {
    let (scala, app) = launch_with(vec![], |event| match event {
        Event::WindowClosed { id: MAIN } => vec![Command::Quit],
        _ => vec![],
    });
    scala.forget();

    assert!(app.close_window());

    assert_eq!(scala.events()[0], Event::WindowClosed { id: MAIN });
    assert!(!scala.events().contains(&requested()));
    assert_eq!(app.window_count(), 0);
    assert_eq!(scala.ends.get(), 1);
    app.end();
}

#[test]
fn the_question_is_always_in_the_main_window_and_an_extra_window_can_close_behind_it() {
    let quit = MenuItem::Standard {
        label: "Quit".to_owned(),
        command: MenuCommand::Quit,
    };
    let (scala, app) = launch(vec![set_question(), set_menu(vec![quit])]);
    app.select(EXTRA);

    assert!(app.click_menu("File > Quit"));

    assert_eq!(open_question(&app), Some(WORKING.to_owned()));
    // The question brings its window to the front.
    assert_eq!(scala.shim.active_window(), Some(MAIN));
    app.select(MAIN);
    send(&scala, &app, &[Command::CloseWindow { id: EXTRA }]);
    assert_eq!(open_question(&app), Some(WORKING.to_owned()));
    assert!(app.answer("wait"));
    assert_eq!(scala.events().last(), Some(&Event::CloseDelayed));
    assert_eq!(app.window_count(), 1);
    app.end();
}

#[test]
fn a_quit_from_the_dock_asks_in_the_main_window_and_the_answer_closes_all_windows() {
    let (scala, app) = launch(vec![set_question()]);
    app.select(EXTRA);
    assert_eq!(scala.shim.should_terminate(), Terminate::Later);
    app.update(|_cx| {});
    assert_eq!(scala.shim.active_window(), Some(MAIN));
    // The platform would wait forever if the question went away with an extra window.
    send(&scala, &app, &[Command::CloseWindow { id: EXTRA }]);
    assert!(scala.replies.borrow().is_empty());
    assert!(app.answer("quit"));
    assert_eq!(*scala.replies.borrow(), [true]);
    app.end();

    let (scala, app) = launch(vec![set_question()]);
    app.close_window();
    assert!(app.answer("quit"));
    assert_eq!(app.window_count(), 0);
    assert_eq!(scala.ends.get(), 1);
    app.end();
}

#[gpui::test]
fn an_extra_window_that_does_not_open_sends_an_event_and_the_app_continues(
    cx: &mut gpui::TestAppContext,
) {
    let scala = Scala::new(&config(vec![]), no_reaction);

    cx.update(|cx| {
        (scala.shim).window_failed(EXTRA, "no display".to_owned(), cx);
    });

    let event = Event::WindowNotOpened {
        id: EXTRA,
        message: "no display".to_owned(),
    };
    assert_eq!(scala.events(), [event]);
    assert_eq!(scala.shim.failure(), None);
    // Scala closed it before GPUI answered, so there is nothing to tell.
    (scala.shim)
        .apply(&encode_commands(&[Command::CloseWindow { id: EXTRA }]))
        .expect("the command is valid");
    cx.update(|cx| {
        (scala.shim).window_failed(EXTRA, "no display".to_owned(), cx);
    });
    assert_eq!(scala.events().len(), 1);
}

#[test]
fn a_window_that_scala_closes_while_gpui_opens_it_never_shows() {
    let (scala, app) = launch_with(vec![], |event| match event {
        Event::WindowOpened { id: MAIN } => vec![Command::CloseWindow { id: EXTRA }],
        _ => vec![],
    });
    assert_eq!(app.window_count(), 1);
    assert!(!scala.events().contains(&Event::WindowOpened { id: EXTRA }));
    assert_eq!(scala.ends.get(), 0);
    app.end();
}

#[test]
fn a_change_draws_only_the_window_that_shows_it() {
    let (scala, app) = launch(vec![]);
    let frames = || (scala.shim.frames_of(MAIN), scala.shim.frames_of(EXTRA));
    let changed_by = |commands: &[Command]| {
        let before = frames();
        send(&scala, &app, commands);
        let after = frames();
        (after.0 > before.0, after.1 > before.1)
    };

    assert_eq!(changed_by(&[text(extra(TEXT), "a")]), (false, true));
    assert_eq!(changed_by(&[text(TEXT, "b")]), (true, false));
    let both = [text(TEXT, "c"), text(extra(TEXT), "c")];
    assert_eq!(changed_by(&both), (true, true));
    let (main, second) = texts(&scala);
    assert_eq!((main[0].as_str(), second[0].as_str()), ("c", "c"));
    // A node that goes away, and one that comes.
    let gone = [
        Command::RemoveChild {
            parent: NodeId(extra(ROOT)),
            child: NodeId(extra(TEXT)),
        },
        Command::RemoveNode {
            id: NodeId(extra(TEXT)),
        },
    ];
    assert_eq!(changed_by(&gone), (false, true));
    let new = [create(300, NodeKind::Div), insert(extra(BUTTON), 0, 300)];
    assert_eq!(changed_by(&new), (false, true));
    app.end();
}

#[test]
fn a_click_and_the_focus_belong_to_one_window() {
    let (scala, mut app) = launch(vec![]);
    app.key("tab");
    assert_eq!(scala.shim.drawn_focus_of(MAIN), Some(NodeId(BUTTON)));
    assert_eq!(scala.shim.drawn_focus_of(EXTRA), None);

    app.select(EXTRA);
    send(&scala, &app, &[focus(extra(FIELD))]);
    app.key("tab");
    app.key("tab");
    app.key("tab");
    assert_eq!(
        scala.shim.drawn_focus_of(EXTRA),
        Some(NodeId(extra(BUTTON)))
    );
    assert_eq!(scala.shim.drawn_focus_of(MAIN), Some(NodeId(BUTTON)));

    scala.forget();
    app.click(NodeId(extra(BUTTON)), Modifiers::none());
    assert_eq!(scala.clicks(), [NodeId(extra(BUTTON))]);
    // The main window has its focus also when it is active again.
    app.select(MAIN);
    scala.forget();
    app.key("enter");
    assert_eq!(scala.clicks(), [NodeId(BUTTON)]);
    app.end();
}

/// The commands come while GPUI opens the window.
#[test]
fn a_new_window_gets_the_focus_that_came_before_it_opened() {
    let (scala, app) = launch(vec![focus(extra(FIELD))]);
    app.select(EXTRA);
    app.type_text("a");
    let field = scala.shim.field_state(NodeId(extra(FIELD)));
    assert_eq!(field.map(|field| field.text), Some("a".to_owned()));
    assert_eq!(scala.shim.drawn_focus_of(MAIN), None);
    app.end();
}

#[test]
fn the_text_of_the_ime_belongs_to_one_window() {
    let (scala, app) = launch(vec![focus(FIELD), focus(extra(FIELD))]);
    send(&scala, &app, &[focus(FIELD), focus(extra(FIELD))]);
    let field = |id| {
        let field = scala
            .shim
            .field_state(NodeId(id))
            .expect("the field is there");
        (field.text, field.marked)
    };
    let state = |text: &str, marked: &str| (text.to_owned(), marked.to_owned());

    assert!(app.compose("하"));
    app.select(EXTRA);
    app.type_text("ab");
    assert!(app.compose("한"));
    assert_eq!(field(extra(FIELD)), state("ab한", "한"));
    assert_eq!(field(FIELD), state("하", "하"));
    assert!(app.commit("한"));
    app.select(MAIN);
    assert!(app.commit("하"));
    app.type_text("c");

    assert_eq!(field(FIELD), state("하c", ""));
    assert_eq!(field(extra(FIELD)), state("ab한", ""));
    app.end();
}

fn save_key() -> Command {
    Command::SetKeyBindings {
        bindings: vec![KeyBinding {
            shortcut: Shortcut {
                key: "s".to_owned(),
                modifiers: Keys::default(),
                secondary: true,
            },
            action: "save".to_owned(),
        }],
    }
}

fn set_menu(items: Vec<MenuItem>) -> Command {
    Command::SetMenus {
        menus: vec![Menu {
            title: "File".to_owned(),
            items,
        }],
    }
}

fn save_item() -> MenuItem {
    MenuItem::Call {
        label: "Save".to_owned(),
        action: "save".to_owned(),
        mark: MenuMark::Unchecked,
    }
}

fn saved(node: u64) -> Event {
    Event::ActionCalled {
        node: NodeId(node),
        action: "save".to_owned(),
    }
}

#[test]
fn a_shortcut_calls_the_action_of_the_window_that_has_the_keyboard() {
    let (scala, app) = launch(vec![
        save_key(),
        handle(ROOT, "save"),
        handle(extra(ROOT), "save"),
    ]);
    assert_eq!(events_of(&scala, || app.key("cmd-s")), [saved(ROOT)]);
    app.select(EXTRA);
    let events = events_of(&scala, || app.key("cmd-s"));
    assert_eq!(events, [saved(extra(ROOT))]);
    app.end();
}

/// Only the extra window handles the action of the item.
#[test]
fn the_menus_follow_the_active_window_and_not_the_last_one_that_was_drawn() {
    let (scala, app) = launch(vec![
        save_key(),
        set_menu(vec![save_item()]),
        handle(extra(ROOT), "save"),
    ]);
    let gray = ["File > Save [cmd-s] (gray)"];
    let ready = ["File > Save [cmd-s]"];
    assert_eq!(app.menu_lines(), gray);
    // The window in the background draws.
    send(&scala, &app, &[text(extra(TEXT), "new")]);
    assert_eq!(app.menu_lines(), gray);

    app.select(EXTRA);
    assert_eq!(app.menu_lines(), ready);
    send(&scala, &app, &[text(TEXT, "new")]);
    assert_eq!(app.menu_lines(), ready);
    let events = events_of(&scala, || assert!(app.click_menu("File > Save")));
    assert_eq!(events, [saved(extra(ROOT))]);

    app.select(MAIN);
    assert_eq!(app.menu_lines(), gray);
    app.select(EXTRA);
    send(&scala, &app, &[Command::CloseWindow { id: EXTRA }]);
    assert_eq!(app.menu_lines(), gray);
    app.end();
}

#[test]
fn a_menu_item_is_for_the_last_active_window_when_no_window_is_active() {
    let (scala, app) = launch(vec![
        set_menu(vec![
            save_item(),
            MenuItem::Standard {
                label: "Close".to_owned(),
                command: MenuCommand::CloseWindow,
            },
        ]),
        handle(ROOT, "save"),
        handle(extra(ROOT), "save"),
    ]);
    app.select(EXTRA);
    app.deactivate();
    let events = events_of(&scala, || assert!(app.click_menu("File > Save")));
    assert_eq!(events, [saved(extra(ROOT))]);
    // The same rule as for the close button.
    let events = events_of(&scala, || assert!(app.click_menu("File > Close")));
    assert_eq!(events, [requested()]);
    assert_eq!(app.window_count(), 2);
    app.end();
}

fn popup_in(button: u64, id: u64) -> Vec<Command> {
    vec![
        create(id, NodeKind::Div),
        size_of(id, 60.0, 30.0),
        Command::SetLayer {
            id: NodeId(id),
            layer: Layer::Popup {
                placement: Placement::Beside {
                    side: Side::Below,
                    alignment: Alignment::Start,
                    gap: pixels(0.0),
                },
            },
        },
        listen_to(id, &[EventKind::Dismiss]),
        insert(button, 0, id),
    ]
}

#[test]
fn a_popup_belongs_to_one_window() {
    let (scala, app) = launch(popup_in(extra(BUTTON), 300));

    let in_main = events_of(&scala, || {
        app.key("escape");
        app.click_at(250.0, 190.0);
    });
    assert_eq!(in_main, []);

    app.select(EXTRA);
    let dismissed = || Event::Dismissed { node: NodeId(300) };
    let by_key = events_of(&scala, || app.key("escape"));
    assert_eq!(by_key, [dismissed()]);
    let by_mouse = events_of(&scala, || app.click_at(250.0, 190.0));
    assert_eq!(by_mouse, [dismissed()]);
    app.end();
}

/// GPUI has one drag for the whole app, and draws it in each window.
#[test]
fn the_copy_of_a_drag_shows_only_in_its_window() {
    let label = |id| {
        vec![
            create(300, NodeKind::Text),
            text(300, "card"),
            insert(id, 0, 300),
        ]
    };
    let (scala, app) = launch(label(BUTTON));
    let cards = |window| {
        let texts = scala.shim.drawn_texts_of(window);
        texts.iter().filter(|text| *text == "card").count()
    };
    let (x, y, _, _) = app.bounds(NodeId(BUTTON)).expect("the button shows");
    app.button_down(x + 5.0, y + 5.0, MouseButton::Left);
    app.move_with(x + 15.0, y + 5.0, Some(MouseButton::Left));
    app.move_with(x + 30.0, y + 5.0, Some(MouseButton::Left));
    assert_eq!(cards(MAIN), 2);

    send(&scala, &app, &[text(extra(TEXT), "new")]);

    assert_eq!(scala.shim.drawn_texts_of(EXTRA)[0], "new");
    assert_eq!(cards(EXTRA), 0);
    app.end();
}

#[test]
fn a_drag_of_one_window_is_not_the_earlier_drag_of_the_other_one() {
    let (scala, app) = launch(vec![]);
    let drag = |button: u64, release: bool| {
        let (x, y, _, _) = app.bounds(NodeId(button)).expect("the button shows");
        app.button_down(x + 5.0, y + 5.0, MouseButton::Left);
        app.move_with(x + 15.0, y + 5.0, Some(MouseButton::Left));
        if release {
            app.button_up(290.0, 5.0, MouseButton::Left);
        }
    };
    app.select(EXTRA);
    drag(extra(BUTTON), true);
    app.select(MAIN);
    drag(BUTTON, false);
    app.select(EXTRA);
    let (x, y, _, _) = (app.bounds(NodeId(extra(TARGET)))).expect("the target shows");

    let events = events_of(&scala, || {
        app.button_up(x + 5.0, y + 5.0, MouseButton::Left)
    });

    assert_eq!(events, []);
    app.end();
}

/// A window that a person minimized has no frames.
#[test]
fn the_mouse_moves_of_a_window_do_not_wait_for_a_frame_of_the_other_one() {
    let moves = |id| listen_to(id, &[EventKind::MouseMove]);
    let (scala, app) = launch(vec![moves(ROOT), moves(extra(ROOT))]);
    app.move_to(250.0, 10.0);
    app.select(EXTRA);
    scala.forget();

    app.move_to(250.0, 20.0);
    assert!(app.next_frame());

    let nodes: Vec<_> = (scala.events().iter())
        .filter_map(|event| match event {
            Event::MouseMove { node, position, .. } => Some((node.0, *position)),
            _ => None,
        })
        .collect();
    let place = |y| Position {
        x: pixels(250.0),
        y: pixels(y),
    };
    assert_eq!(nodes.last(), Some(&(extra(ROOT), place(20.0))));
    app.end();
}

#[test]
fn scala_brings_a_window_to_the_front() {
    let (scala, app) = launch(vec![]);
    let front = |id| Command::BringWindowToFront { id };
    let is_active = |id| {
        let handle = scala.shim.window_handle(id).expect("the window is open");
        let mut active = false;
        app.update(|cx| {
            active = (handle.update(cx, |_view, window, _cx| window.is_window_active()))
                .unwrap_or_default();
        });
        active
    };
    assert_eq!((is_active(MAIN), is_active(EXTRA)), (true, false));
    send(&scala, &app, &[front(EXTRA)]);
    assert_eq!((is_active(MAIN), is_active(EXTRA)), (false, true));
    send(&scala, &app, &[front(MAIN)]);
    assert_eq!((is_active(MAIN), is_active(EXTRA)), (true, false));
    app.end();
}

/// The window closes with the focus, an unfinished text, a popup, a drag and a dialog.
#[test]
fn a_window_can_close_while_a_person_uses_it() {
    let (scala, app) = launch(popup_in(extra(BUTTON), 300));
    app.select(EXTRA);
    send(&scala, &app, &[focus(extra(FIELD))]);
    assert!(app.compose("하"));
    let (x, y, _, _) = (app.bounds(NodeId(extra(BUTTON)))).expect("the button shows");
    app.button_down(x + 5.0, y + 5.0, MouseButton::Left);
    app.move_with(x + 15.0, y + 5.0, Some(MouseButton::Left));
    let dialog = Command::ChoosePaths {
        request: RequestId(7),
        kind: crate::protocol::PathKind::Folders,
        options: crate::protocol::OpenOptions {
            count: crate::protocol::PathCount::One,
            button_label: None,
        },
    };
    send(&scala, &app, &[dialog]);
    assert!(app.has_open_dialog());

    let removal = [
        Command::CloseWindow { id: EXTRA },
        Command::RemoveNode {
            id: NodeId(extra(ROOT)),
        },
    ];
    send(&scala, &app, &removal);

    assert_eq!(app.window_count(), 1);
    app.select(MAIN);
    let answer = events_of(&scala, || {
        app.choose_paths(None);
    });
    assert!(matches!(answer[..], [Event::PathsChosen { .. }]));
    // The main window works, and shows no copy of the drag.
    let events = events_of(&scala, || app.click_at(x + 5.0, y + 5.0));
    assert!(matches!(events[..], [Event::Click { .. }]), "{events:?}");
    assert_eq!(scala.shim.field_state(NodeId(extra(FIELD))), None);
    app.end();
}
