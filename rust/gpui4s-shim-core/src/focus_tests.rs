//! The key events, the focus and the Tab key in a test window.

use super::*;
use crate::protocol::{
    FlexFactor, Focusability, KeyPress, Keystroke, Modifiers as Keys, Overflow, StylePropertyName,
};

const FOCUS_EVENTS: &[EventKind] = &[EventKind::Focus, EventKind::Blur];
const KEY_EVENTS: &[EventKind] = &[EventKind::KeyDown, EventKind::KeyUp];
const NO_KEYS: Keys = Keys {
    control: false,
    alt: false,
    shift: false,
    platform: false,
    function: false,
};

fn can_have_focus(id: u64, focusability: Focusability) -> Command {
    Command::SetFocusability {
        id: NodeId(id),
        focusability,
    }
}

fn tab_stop(id: u64, index: i32) -> Command {
    can_have_focus(id, Focusability::TabStop { index })
}

fn focus(id: u64) -> Command {
    Command::FocusNode { id: NodeId(id) }
}

fn focused(node: u64) -> Event {
    Event::Focus { node: NodeId(node) }
}

fn blurred(node: u64) -> Event {
    Event::Blur { node: NodeId(node) }
}

fn stroke(key: &str, key_char: Option<&str>, modifiers: Keys) -> Keystroke {
    Keystroke {
        key: key.to_owned(),
        key_char: key_char.map(str::to_owned),
        modifiers,
    }
}

fn key_down(node: u64, key: &str) -> Event {
    Event::KeyDown {
        node: NodeId(node),
        keystroke: stroke(key, None, NO_KEYS),
        press: KeyPress::New,
    }
}

fn key_up(node: u64, key: &str) -> Event {
    Event::KeyUp {
        node: NodeId(node),
        keystroke: stroke(key, None, NO_KEYS),
    }
}

fn remove_from(parent: u64, id: u64) -> [Command; 2] {
    [
        Command::RemoveChild {
            parent: NodeId(parent),
            child: NodeId(id),
        },
        Command::RemoveNode { id: NodeId(id) },
    ]
}

fn row(id: u64) -> Vec<Command> {
    vec![
        create(id, NodeKind::Div),
        style(
            id,
            vec![
                StyleProperty::Width(length(100.0)),
                StyleProperty::Height(length(40.0)),
                StyleProperty::FlexShrink(FlexFactor::new(0.0).expect("valid")),
            ],
        ),
    ]
}

/// The window 1 shows 1, a column with the rows 2, 3 and 4 of 100 x 40 pixels.
fn rows_app(commands: &[Command]) -> (Scala, TestApp) {
    rows_app_with(commands, no_reaction)
}

fn rows_app_with(commands: &[Command], react: Reaction) -> (Scala, TestApp) {
    let mut config = vec![
        create(1, NodeKind::Div),
        style(
            1,
            vec![
                StyleProperty::Display(Display::Flex),
                StyleProperty::FlexDirection(FlexDirection::Column),
            ],
        ),
    ];
    for (at, id) in (0..).zip(2..=4) {
        config.extend(row(id));
        config.push(insert(1, at, id));
    }
    config.extend_from_slice(commands);
    config.push(open(1, 1));
    let scala = Scala::new(&config, react);
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    (scala, app)
}

fn focus_of(scala: &Scala) -> Option<u64> {
    scala.shim.drawn_focus().map(|node| node.0)
}

fn width(app: &TestApp, node: u64) -> f32 {
    app.bounds(NodeId(node)).expect("the node shows").2
}

fn top(app: &TestApp, node: u64) -> f32 {
    app.bounds(NodeId(node)).expect("the node shows").1
}

/// The nodes that get the focus after each key.
fn focus_after(scala: &Scala, app: &TestApp, keys: &[&str]) -> Vec<Option<u64>> {
    keys.iter()
        .map(|key| {
            app.key(key);
            focus_of(scala)
        })
        .collect()
}

#[test]
fn only_the_node_with_the_focus_and_the_nodes_around_it_get_the_keys() {
    let (scala, app) = rows_app(&[
        listen_to(1, KEY_EVENTS),
        listen_to(2, KEY_EVENTS),
        listen_to(3, KEY_EVENTS),
        can_have_focus(2, Focusability::Focusable),
    ]);
    app.key("escape");
    assert_eq!(scala.events(), [], "nothing has the focus");

    send(&scala, &app, &[focus(2)]);
    app.key("escape");
    assert_eq!(
        scala.events(),
        [
            key_down(2, "escape"),
            key_down(1, "escape"),
            key_up(2, "escape"),
            key_up(1, "escape"),
        ]
    );
    app.end();
}

#[test]
fn a_key_event_has_the_text_the_modifiers_and_the_repeat() {
    let (scala, app) = rows_app(&[
        listen_to(2, &[EventKind::KeyDown]),
        can_have_focus(2, Focusability::Focusable),
    ]);
    send(&scala, &app, &[focus(2)]);
    app.key_down("ctrl-alt-shift-cmd-fn-x", false);
    app.key_down("a->é", true);
    let all = Keys {
        control: true,
        alt: true,
        shift: true,
        platform: true,
        function: true,
    };
    let down = |keystroke, press| Event::KeyDown {
        node: NodeId(2),
        keystroke,
        press,
    };
    assert_eq!(
        scala.events(),
        [
            down(stroke("x", None, all), KeyPress::New),
            down(stroke("a", Some("é"), NO_KEYS), KeyPress::Held),
        ]
    );
    app.end();
}

#[test]
fn a_key_does_not_wait_for_a_frame_and_takes_the_waiting_moves_with_it() {
    let (scala, app) = rows_app(&[
        listen_to(2, &[EventKind::KeyDown, EventKind::MouseMove]),
        can_have_focus(2, Focusability::Focusable),
    ]);
    send(&scala, &app, &[focus(2)]);
    app.move_to(5.0, 5.0);
    assert_eq!(scala.events(), []);
    app.key_down("a", false);
    assert_eq!(scala.batches(), [2]);
    assert!(matches!(scala.events()[0], Event::MouseMove { .. }));
    assert_eq!(scala.events()[1], key_down(2, "a"));
    app.end();
}

#[test]
fn tab_goes_through_the_tab_stops_in_their_order_and_back() {
    let (scala, app) = rows_app(&[
        listen_to(1, KEY_EVENTS),
        // The index is more important than the place in the tree.
        tab_stop(2, 1),
        tab_stop(3, 0),
        tab_stop(4, 0),
    ]);
    assert_eq!(
        focus_after(&scala, &app, &["tab", "tab", "tab", "tab"]),
        [Some(3), Some(4), Some(2), Some(3)]
    );
    assert_eq!(
        focus_after(&scala, &app, &["shift-tab", "shift-tab"]),
        [Some(2), Some(4)]
    );
    // The nodes do not get the press of the Tab key, as with a key binding in GPUI.
    let has_down = |event: &Event| matches!(event, Event::KeyDown { .. });
    assert!(!scala.events().iter().any(has_down));

    scala.forget();
    assert_eq!(focus_after(&scala, &app, &["ctrl-tab"]), [Some(4)]);
    assert!(scala.events().iter().any(has_down), "another shortcut");
    app.end();
}

#[test]
fn tab_skips_a_node_that_is_not_a_tab_stop_and_a_click_does_not() {
    let (scala, mut app) = rows_app(&[
        tab_stop(2, 0),
        can_have_focus(3, Focusability::Focusable),
        tab_stop(4, 0),
    ]);
    assert_eq!(
        focus_after(&scala, &app, &["tab", "tab", "tab"]),
        [Some(2), Some(4), Some(2)]
    );
    assert!(app.click(NodeId(3), Modifiers::none()));
    assert_eq!(focus_of(&scala), Some(3));
    assert_eq!(focus_after(&scala, &app, &["tab"]), [Some(4)]);

    send(&scala, &app, &[tab_stop(3, 0)]);
    assert_eq!(focus_after(&scala, &app, &["shift-tab"]), [Some(3)]);
    send(&scala, &app, &[can_have_focus(4, Focusability::Focusable)]);
    assert_eq!(focus_after(&scala, &app, &["tab"]), [Some(2)]);
    app.end();
}

#[test]
fn tab_does_nothing_in_an_app_with_no_tab_stop() {
    let (scala, app) = rows_app(&[can_have_focus(2, Focusability::Focusable)]);
    assert_eq!(focus_after(&scala, &app, &["tab"]), [None]);
    app.end();
}

#[test]
fn a_node_hears_when_it_gets_and_loses_the_focus_and_the_old_node_comes_first() {
    let (scala, app) = rows_app(&[
        listen_to(2, FOCUS_EVENTS),
        listen_to(3, FOCUS_EVENTS),
        tab_stop(2, 0),
        tab_stop(3, 0),
    ]);
    app.key("tab");
    assert_eq!(scala.events(), [focused(2)]);
    app.key("tab");
    app.key("shift-tab");
    assert_eq!(
        scala.events()[1..],
        [blurred(2), focused(3), blurred(3), focused(2)]
    );
    assert_eq!(scala.batches(), [1, 2, 2]);

    // Another app gets the keyboard, as in GPUI.
    scala.forget();
    app.deactivate();
    assert_eq!(scala.events(), [blurred(2)]);
    app.end();
}

#[test]
fn a_node_that_listens_to_one_of_the_2_focus_events_gets_only_that_one() {
    let (scala, app) = rows_app(&[
        listen_to(2, &[EventKind::Blur]),
        listen_to(3, &[EventKind::Focus]),
        tab_stop(2, 0),
        tab_stop(3, 0),
    ]);
    app.key("tab");
    app.key("tab");
    app.key("tab");
    assert_eq!(scala.events(), [blurred(2), focused(3)]);

    // A listener that comes later works too, and one that goes away gets nothing.
    scala.forget();
    send(
        &scala,
        &app,
        &[stop_listening(2), listen_to(3, FOCUS_EVENTS)],
    );
    app.key("tab");
    app.key("tab");
    assert_eq!(scala.events(), [focused(3), blurred(3)]);
    app.end();
}

/// The app answers an event of the focus with a batch, and the window shows it.
#[test]
fn a_batch_from_inside_a_focus_event_draws_the_window_again() {
    let mut commands = vec![
        create(9, NodeKind::Text),
        insert(2, 0, 9),
        listen_to(2, FOCUS_EVENTS),
        tab_stop(2, 0),
    ];
    commands.push(text(9, "before"));
    let (scala, app) = rows_app_with(&commands, |event| match event {
        Event::Focus { .. } => vec![text(9, "after")],
        _ => vec![],
    });
    app.key("tab");
    assert_eq!(scala.shim.drawn_texts(), ["after"]);
    app.end();
}

#[test]
fn a_new_node_gets_the_focus_in_the_batch_that_makes_it_and_hears_it() {
    let (scala, app) = rows_app(&[]);
    let mut batch = row(5);
    batch.extend([
        insert(1, 0, 5),
        listen_to(5, FOCUS_EVENTS),
        can_have_focus(5, Focusability::Focusable),
        focus(5),
    ]);
    send(&scala, &app, &batch);
    assert_eq!(focus_of(&scala), Some(5));
    assert_eq!(scala.events(), [focused(5)]);
    app.end();
}

#[test]
fn a_node_that_no_window_shows_does_not_get_the_focus() {
    let (scala, app) = rows_app(&[tab_stop(2, 0)]);
    app.key("tab");
    let mut batch = row(5);
    batch.extend([can_have_focus(5, Focusability::Focusable), focus(5)]);
    send(&scala, &app, &batch);
    // The last command wins, also when the batch removes the node after it.
    let mut batch = vec![tab_stop(3, 0), focus(3)];
    batch.extend(remove_from(1, 3));
    send(&scala, &app, &batch);
    assert_eq!(focus_of(&scala), Some(2));
    app.end();
}

/// Point 4 of the goal.
#[test]
fn a_node_keeps_its_focus_when_the_nodes_around_it_change() {
    let index = |value| ChildIndex::new(value).expect("a valid index");
    let changes: Vec<(&str, Vec<Command>)> = vec![
        ("a sibling before it goes away", remove_from(1, 2).to_vec()),
        ("a sibling after it goes away", remove_from(1, 4).to_vec()),
        (
            "it moves",
            vec![Command::MoveChild {
                parent: NodeId(1),
                from: index(1),
                to: index(0),
            }],
        ),
        ("a container listens", vec![listen(1)]),
        ("it gets another tab index", vec![tab_stop(3, 7)]),
        (
            "it is no tab stop any more",
            vec![can_have_focus(3, Focusability::Focusable)],
        ),
        ("it listens", vec![listen(3)]),
    ];
    for (what, change) in changes {
        let (scala, app) = rows_app(&[tab_stop(3, 0), listen_to(3, FOCUS_EVENTS)]);
        app.key("tab");
        scala.forget();
        send(&scala, &app, &change);
        assert_eq!(focus_of(&scala), Some(3), "{what}");
        assert_eq!(scala.events(), [], "{what}");
        app.end();
    }
}

#[test]
fn the_focus_is_gone_with_its_node_and_tab_starts_again() {
    let gone: [(&str, Vec<Command>); 2] = [
        ("removed", remove_from(1, 3).to_vec()),
        (
            "not focusable",
            vec![can_have_focus(3, Focusability::NotFocusable)],
        ),
    ];
    for (what, change) in gone {
        let (scala, app) = rows_app(&[
            tab_stop(2, 0),
            tab_stop(3, 0),
            tab_stop(4, 0),
            listen_to(1, KEY_EVENTS),
            listen_to(3, FOCUS_EVENTS),
        ]);
        app.key("tab");
        app.key("tab");
        assert_eq!(focus_of(&scala), Some(3));
        scala.forget();
        send(&scala, &app, &change);
        assert_eq!(focus_of(&scala), None, "{what}");
        app.key("a");
        assert_eq!(scala.events(), [], "{what}: no node gets a key");
        assert_eq!(focus_after(&scala, &app, &["tab"]), [Some(2)], "{what}");
        app.end();
    }
}

#[test]
fn enter_and_space_click_the_node_with_the_focus() {
    let (scala, app) = rows_app(&[listen(2), listen(3), tab_stop(2, 0), tab_stop(3, 0)]);
    app.key("enter");
    assert_eq!(scala.events(), [], "nothing has the focus");
    app.key("tab");
    app.key("enter");
    app.key("space");
    assert_eq!(scala.clicks(), [NodeId(2), NodeId(2)]);
    assert!(scala.events().iter().all(|event| matches!(
        event,
        Event::Click {
            source: ClickSource::Keyboard,
            ..
        }
    )));
    app.end();
}

#[test]
fn the_styles_for_the_focus_show_as_in_gpui() {
    let wide = |id, state, width| style_in(id, state, vec![StyleProperty::Width(length(width))]);
    let mut commands = vec![
        wide(2, StyleState::Focus, 120.0),
        wide(2, StyleState::FocusVisible, 130.0),
        tab_stop(2, 0),
        tab_stop(3, 0),
    ];
    // 5 is inside 3.
    commands.extend(row(5));
    commands.extend([
        insert(3, 0, 5),
        wide(5, StyleState::InFocus, 60.0),
        can_have_focus(5, Focusability::Focusable),
        // It cannot have the focus, so its style never shows.
        wide(4, StyleState::Focus, 140.0),
    ]);
    let (scala, mut app) = rows_app(&commands);
    let widths = |app: &TestApp| [2, 3, 4, 5].map(|id| width(app, id));
    assert_eq!(widths(&app), [100.0; 4]);
    app.key("tab");
    assert_eq!(widths(&app), [130.0, 100.0, 100.0, 100.0]);
    app.key("tab");
    assert_eq!(widths(&app), [100.0, 100.0, 100.0, 60.0]);
    assert!(app.click(NodeId(2), Modifiers::none()));
    assert_eq!(widths(&app), [120.0, 100.0, 100.0, 100.0]);

    send(
        &scala,
        &app,
        &[Command::ClearStyle {
            id: NodeId(2),
            state: StyleState::Focus,
            properties: vec![StylePropertyName::Width],
        }],
    );
    assert_eq!(widths(&app), [100.0; 4]);
    app.end();
}

/// 1 has the list 10 of 100 x 60 pixels after the rows. The list has the container 20, and that one
/// has the rows 11 to 15 of 100 x 40 pixels.
fn list_app() -> (Scala, TestApp) {
    let mut commands = row(10);
    commands.extend([
        style(
            10,
            vec![
                StyleProperty::Height(length(60.0)),
                StyleProperty::OverflowY(Overflow::Scroll),
            ],
        ),
        create(20, NodeKind::Div),
        insert(10, 0, 20),
    ]);
    for (at, id) in (0..).zip(11..=15) {
        commands.extend(row(id));
        commands.extend([insert(20, at, id), tab_stop(id, 0)]);
    }
    commands.push(insert(1, 3, 10));
    rows_app(&commands)
}

#[test]
fn a_node_that_gets_the_focus_from_the_keyboard_or_from_scala_comes_into_view() {
    let (scala, mut app) = list_app();
    let list = top(&app, 10);
    app.key("tab");
    assert_eq!(top(&app, 11), list);
    app.key("tab");
    // The row 12 is at 40 to 80, so the list scrolls by 20.
    assert_eq!(top(&app, 12), list + 20.0);
    app.key("shift-tab");
    assert_eq!(top(&app, 11), list);
    send(&scala, &app, &[focus(15)]);
    assert_eq!(top(&app, 15), list + 20.0);

    // The node has the focus already, and a person scrolled away from it.
    let up = gpui::ScrollDelta::Pixels(gpui::point(px(0.0), px(1000.0)));
    assert!(app.scroll(NodeId(10), up));
    assert_eq!(top(&app, 11), list);
    send(&scala, &app, &[focus(15)]);
    assert_eq!(top(&app, 15), list + 20.0);

    // A later frame does not scroll again.
    assert!(app.scroll(NodeId(10), up));
    send(&scala, &app, &[listen(1)]);
    assert_eq!(top(&app, 11), list);
    app.end();
}

/// The list of 60 pixels is inside a container of 50 pixels, so both must scroll.
#[test]
fn each_container_around_the_node_scrolls() {
    let (scala, app) = list_app();
    let mut commands = remove_from(1, 2).to_vec();
    commands.extend(remove_from(1, 3));
    commands.extend(remove_from(1, 4));
    commands.extend(row(30));
    // It is below the list, so the outer container could scroll too far.
    commands.extend(row(31));
    commands.extend([
        style(
            30,
            vec![
                StyleProperty::Height(length(50.0)),
                StyleProperty::OverflowY(Overflow::Scroll),
            ],
        ),
        Command::RemoveChild {
            parent: NodeId(1),
            child: NodeId(10),
        },
        insert(30, 0, 10),
        insert(30, 1, 31),
        insert(1, 0, 30),
        focus(14),
    ]);
    send(&scala, &app, &commands);
    // The row ends at the end of both containers, and nothing scrolls more than that.
    assert_eq!(top(&app, 14), 10.0);
    assert_eq!(top(&app, 10), -10.0);
    app.end();
}

/// The border is a part of the node, also when only the style for the focus has it.
#[test]
fn the_border_of_the_node_comes_into_view_too() {
    let (scala, app) = list_app();
    let list = top(&app, 10);
    let border = |state, width| {
        let width = AbsoluteLength::InPixels(pixels(width));
        style_in(
            13,
            state,
            vec![
                StyleProperty::BorderTopWidth(width),
                StyleProperty::BorderBottomWidth(width),
            ],
        )
    };
    let states = [
        StyleState::Base,
        StyleState::InFocus,
        StyleState::Focus,
        StyleState::FocusVisible,
    ];
    app.key("tab");
    for (state, width) in states.into_iter().zip([2.0, 3.0, 4.0, 5.0]) {
        send(&scala, &app, &[focus(11)]);
        send(&scala, &app, &[border(state, width), focus(13)]);
        // The list has 60 pixels, and the row has 40.
        assert_eq!(top(&app, 13), list + 20.0, "{state:?}");
        send(&scala, &app, &[focus(15)]);
        send(&scala, &app, &[focus(13)]);
        assert_eq!(top(&app, 13), list, "{state:?}");
    }
    app.end();
}

#[test]
fn a_click_does_not_scroll_the_list() {
    let (scala, app) = list_app();
    let list = top(&app, 10);
    // Only a part of the row 12 shows.
    app.click_at(5.0, list + 50.0);
    assert_eq!(focus_of(&scala), Some(12));
    assert_eq!(top(&app, 12), list + 40.0);
    app.end();
}

/// While GPUI draws a question, no key and no focus reaches the nodes behind it.
#[test]
fn a_drawn_question_keeps_the_keyboard_until_the_answer() {
    let (scala, app) = rows_app(&[
        set_question(),
        listen_to(1, KEY_EVENTS),
        listen_to(3, &[EventKind::Focus]),
        listen(2),
        tab_stop(2, 0),
        tab_stop(3, 0),
    ]);
    app.draw_questions_in_the_window();
    app.key("tab");
    assert_eq!(focus_of(&scala), Some(2));
    app.close_window();
    assert!(app.draws_a_question());
    scala.forget();
    for key in ["a", "enter", "tab", "shift-tab"] {
        app.key(key);
        assert_eq!(focus_of(&scala), None, "{key}");
    }
    send(&scala, &app, &[focus(3)]);
    app.key("a");
    assert_eq!(focus_of(&scala), None);
    assert_eq!(scala.events(), []);

    // The first button, "wait", is in the middle of the window.
    app.click_at(150.0, 105.0);
    assert!(!app.draws_a_question());
    assert_eq!(focus_of(&scala), Some(3), "the command waited");
    assert!(scala.events().contains(&focused(3)));
    app.end();
}

#[test]
fn the_focus_comes_back_after_a_drawn_question() {
    let (scala, app) = rows_app(&[set_question(), tab_stop(2, 0), tab_stop(3, 0)]);
    app.draw_questions_in_the_window();
    app.key("tab");
    app.close_window();
    app.click_at(150.0, 105.0);
    assert_eq!(focus_of(&scala), Some(2));
    app.end();
}
