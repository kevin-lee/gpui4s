//! The mouse events, the scroll events and the styles of the states in a test window.

use gpui::{MouseButton as Button, ScrollDelta as Delta, point, px};

use super::*;
use crate::protocol::{HoverEvent, MouseButton, Overflow, ScrollDelta};

const ALL_MOUSE: &[EventKind] = &[
    EventKind::MouseDown,
    EventKind::MouseUp,
    EventKind::MouseMove,
    EventKind::Hover,
    EventKind::Scroll,
];

fn at(x: f32, y: f32) -> Position {
    Position {
        x: pixels(x),
        y: pixels(y),
    }
}

fn moved(node: u64, x: f32, y: f32) -> Event {
    Event::MouseMove {
        node: NodeId(node),
        position: at(x, y),
        pressed: None,
        modifiers: Default::default(),
    }
}

fn hover(node: u64, event: HoverEvent) -> Event {
    Event::Hover {
        node: NodeId(node),
        event,
    }
}

fn down(node: u64, button: MouseButton, position: Position) -> Event {
    Event::MouseDown {
        node: NodeId(node),
        button,
        position,
        modifiers: Default::default(),
        count: ClickCount::new(1).expect("a valid count"),
    }
}

fn up(node: u64, button: MouseButton, position: Position) -> Event {
    Event::MouseUp {
        node: NodeId(node),
        button,
        position,
        modifiers: Default::default(),
        count: ClickCount::new(1).expect("a valid count"),
    }
}

fn boxed(id: u64, width: f32, height: f32) -> Vec<Command> {
    vec![
        create(id, NodeKind::Div),
        style(
            id,
            vec![
                StyleProperty::Width(length(width)),
                StyleProperty::Height(length(height)),
                StyleProperty::FlexShrink(crate::protocol::FlexFactor::new(0.0).expect("valid")),
            ],
        ),
    ]
}

/// The window 1 shows 1, a column with the boxes 2 and 3 of 100 x 50 pixels. The box 3 is at (0, 50).
fn boxes_app(commands: &[Command]) -> (Scala, TestApp) {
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
    config.extend(boxed(2, 100.0, 50.0));
    config.extend(boxed(3, 100.0, 50.0));
    config.extend([insert(1, 0, 2), insert(1, 1, 3)]);
    config.extend_from_slice(commands);
    config.push(open(1, 1));
    let scala = Scala::new(&config, no_reaction);
    let app = TestApp::launch(&scala.shim);
    // The mouse starts at (0, 0), which is over the box 2.
    app.move_to(250.0, 150.0);
    app.next_frame();
    scala.forget();
    (scala, app)
}

fn width(app: &TestApp, node: u64) -> f32 {
    app.bounds(NodeId(node)).expect("the node shows").2
}

fn top(app: &TestApp, node: u64) -> f32 {
    app.bounds(NodeId(node)).expect("the node shows").1
}

#[test]
fn each_button_sends_down_and_up_only_to_the_node_below_the_mouse() {
    let (scala, app) = boxes_app(&[
        listen_to(2, &[EventKind::MouseDown, EventKind::MouseUp]),
        listen_to(3, &[EventKind::MouseUp]),
    ]);
    let buttons = [
        (Button::Left, MouseButton::Left),
        (Button::Right, MouseButton::Right),
        (Button::Middle, MouseButton::Middle),
        (
            Button::Navigate(gpui::NavigationDirection::Back),
            MouseButton::NavigateBack,
        ),
        (
            Button::Navigate(gpui::NavigationDirection::Forward),
            MouseButton::NavigateForward,
        ),
    ];
    for (pressed, button) in buttons {
        app.button_down(10.0, 20.0, pressed);
        app.button_up(11.0, 21.0, pressed);
        app.button_down(10.0, 70.0, pressed);
        app.button_up(10.0, 71.0, pressed);
        app.button_down(200.0, 20.0, pressed);
        assert_eq!(
            scala.events(),
            [
                down(2, button, at(10.0, 20.0)),
                up(2, button, at(11.0, 21.0)),
                up(3, button, at(10.0, 71.0)),
            ]
        );
        scala.forget();
    }
    app.end();
}

#[test]
fn a_mouse_event_goes_to_the_inner_node_first_and_then_to_the_outer_one() {
    let (scala, app) = boxes_app(&[
        listen_to(1, &[EventKind::MouseDown, EventKind::MouseMove]),
        listen_to(2, &[EventKind::MouseDown, EventKind::MouseMove]),
    ]);
    app.move_to(5.0, 6.0);
    app.button_down(5.0, 6.0, Button::Left);
    assert_eq!(
        scala.events(),
        [
            moved(2, 5.0, 6.0),
            moved(1, 5.0, 6.0),
            down(2, MouseButton::Left, at(5.0, 6.0)),
            down(1, MouseButton::Left, at(5.0, 6.0)),
        ]
    );
    app.end();
}

/// The rule that makes gpui4s as good as Rust: `update` gets each move, and `view` runs one time.
#[test]
fn all_moves_of_a_frame_arrive_in_one_batch_before_the_window_draws() {
    let (scala, app) = boxes_app(&[listen_to(2, &[EventKind::MouseMove])]);
    for x in 1..=5 {
        app.move_to(x as f32, 1.0);
    }
    // This one is not over the node.
    app.move_to(1.0, 70.0);
    assert_eq!(scala.events(), []);

    app.next_frame();
    let expected: Vec<Event> = (1..=5).map(|x| moved(2, x as f32, 1.0)).collect();
    assert_eq!(scala.events(), expected);
    assert_eq!(scala.batches(), [5]);

    app.next_frame();
    assert_eq!(scala.batches(), [5], "nothing waits any more");
    app.move_with(7.0, 8.0, Some(Button::Right));
    app.next_frame();
    assert_eq!(
        scala.events()[5..],
        [Event::MouseMove {
            node: NodeId(2),
            position: at(7.0, 8.0),
            pressed: Some(MouseButton::Right),
            modifiers: Default::default(),
        }]
    );
    app.end();
}

#[test]
fn another_event_takes_the_waiting_moves_with_it() {
    let (scala, app) = boxes_app(&[listen_to(2, &[EventKind::MouseMove, EventKind::MouseDown])]);
    app.move_to(1.0, 1.0);
    app.move_to(2.0, 1.0);
    app.button_down(2.0, 1.0, Button::Left);
    let expected = [
        moved(2, 1.0, 1.0),
        moved(2, 2.0, 1.0),
        down(2, MouseButton::Left, at(2.0, 1.0)),
    ];
    assert_eq!(scala.events(), expected);
    assert_eq!(scala.batches(), [3]);

    app.next_frame();
    assert_eq!(scala.events(), expected, "each move arrives one time");
    app.move_to(3.0, 1.0);
    app.next_frame();
    assert_eq!(scala.events().last(), Some(&moved(2, 3.0, 1.0)));
    app.end();
}

/// In a browser, Scala can send a batch between a move and the next frame.
#[test]
fn a_waiting_move_goes_away_with_its_node_and_with_its_listener() {
    let listeners = [
        listen_to(2, &[EventKind::MouseMove]),
        listen_to(3, &[EventKind::MouseMove]),
    ];
    let removed = [
        Command::RemoveChild {
            parent: NodeId(1),
            child: NodeId(2),
        },
        Command::RemoveNode { id: NodeId(2) },
    ];
    for change in [&removed[..], &[listen_to(2, &[EventKind::Click])]] {
        let (scala, app) = boxes_app(&listeners);
        app.move_to(1.0, 1.0);
        app.move_to(1.0, 70.0);
        send(&scala, &app, change);
        app.next_frame();
        assert_eq!(scala.events(), [moved(3, 1.0, 70.0)], "{change:?}");
        app.end();
    }
}

#[test]
fn a_waiting_move_arrives_before_a_wake_and_before_the_window_closes() {
    let (scala, app) = boxes_app(&[listen_to(2, &[EventKind::MouseMove])]);
    app.move_to(1.0, 1.0);
    app.update(|cx| scala.shim.woken(cx));
    assert_eq!(scala.events(), [moved(2, 1.0, 1.0)]);

    app.move_to(2.0, 1.0);
    assert!(app.close_window());
    assert_eq!(scala.events()[1..], [moved(2, 2.0, 1.0), CLOSED]);
    app.end();
}

#[test]
fn hover_sends_one_event_when_the_mouse_enters_and_one_when_it_leaves() {
    let (scala, app) = boxes_app(&[listen_to(2, &[EventKind::Hover])]);
    app.move_to(1.0, 1.0);
    app.move_to(2.0, 2.0);
    assert_eq!(scala.events(), [hover(2, HoverEvent::Entered)]);
    app.move_to(1.0, 70.0);
    app.move_to(1.0, 80.0);
    assert_eq!(scala.events()[1..], [hover(2, HoverEvent::Left)]);
    app.end();
}

/// A node that moves below a mouse that does not move gets the event too.
#[test]
fn hover_follows_a_change_of_the_layout() {
    let (scala, app) = boxes_app(&[
        listen_to(2, &[EventKind::Hover]),
        listen_to(3, &[EventKind::Hover]),
    ]);
    app.move_to(1.0, 1.0);
    scala.forget();
    let index = |value| ChildIndex::new(value).expect("a valid index");
    send(
        &scala,
        &app,
        &[Command::MoveChild {
            parent: NodeId(1),
            from: index(0),
            to: index(1),
        }],
    );
    let mut events = scala.events();
    events.sort_by_key(|event| event.target().map(|(node, _)| node.0));
    assert_eq!(
        events,
        [hover(2, HoverEvent::Left), hover(3, HoverEvent::Entered)]
    );
    app.end();
}

#[test]
fn the_hover_style_shows_only_while_the_mouse_is_over_the_node() {
    let wide = |state, width| style_in(2, state, vec![StyleProperty::Width(length(width))]);
    let (scala, app) = boxes_app(&[wide(StyleState::Hover, 150.0)]);
    assert_eq!(width(&app, 2), 100.0);
    app.move_to(1.0, 1.0);
    assert_eq!(width(&app, 2), 150.0);
    // The properties change while the mouse is over the node.
    send(&scala, &app, &[wide(StyleState::Hover, 160.0)]);
    assert_eq!(width(&app, 2), 160.0);
    app.move_to(1.0, 70.0);
    assert_eq!(width(&app, 2), 100.0);

    app.move_to(1.0, 1.0);
    send(
        &scala,
        &app,
        &[Command::ClearStyle {
            id: NodeId(2),
            state: StyleState::Hover,
            properties: vec![crate::protocol::StylePropertyName::Width],
        }],
    );
    assert_eq!(width(&app, 2), 100.0);
    assert_eq!(scala.events(), [], "a style sends no event");
    app.end();
}

/// The node has no listener and no hover style, so only the shim makes GPUI look for the mouse.
#[test]
fn the_active_style_shows_from_the_press_to_the_release() {
    let active = style_in(
        2,
        StyleState::Active,
        vec![StyleProperty::Width(length(150.0))],
    );
    let (_scala, app) = boxes_app(&[active]);
    app.move_to(1.0, 1.0);
    assert_eq!(width(&app, 2), 100.0);
    app.button_down(1.0, 1.0, Button::Left);
    assert_eq!(width(&app, 2), 150.0);
    // The release does not have to be over the node.
    app.button_up(1.0, 70.0, Button::Left);
    assert_eq!(width(&app, 2), 100.0);
    app.button_down(1.0, 70.0, Button::Left);
    assert_eq!(width(&app, 2), 100.0);
    app.end();
}

#[test]
fn the_active_style_wins_over_the_hover_style_and_that_one_over_the_base() {
    let (_scala, app) = boxes_app(&[
        style_in(
            2,
            StyleState::Hover,
            vec![StyleProperty::Width(length(150.0))],
        ),
        style_in(
            2,
            StyleState::Active,
            vec![StyleProperty::Width(length(200.0))],
        ),
    ]);
    app.move_to(1.0, 1.0);
    assert_eq!(width(&app, 2), 150.0);
    app.button_down(1.0, 1.0, Button::Left);
    assert_eq!(width(&app, 2), 200.0);
    app.end();
}

/// 1 has the box 2, the list 10 of 100 x 60 pixels, and the box 3. The list has the rows 11 to 15 of
/// 100 x 40 pixels, so a person can scroll it by 140 pixels.
fn list_app(commands: &[Command]) -> (Scala, TestApp) {
    let mut config = boxed(10, 100.0, 60.0);
    config.push(style(10, vec![StyleProperty::OverflowY(Overflow::Scroll)]));
    for (at, id) in (0..).zip(11..=15) {
        config.extend(boxed(id, 100.0, 40.0));
        config.push(insert(10, at, id));
    }
    config.push(insert(1, 1, 10));
    config.extend_from_slice(commands);
    boxes_app(&config)
}

fn scroll_down(app: &mut TestApp, node: u64, y: f32) {
    assert!(app.scroll(NodeId(node), Delta::Pixels(point(px(0.0), px(-y)))));
}

#[test]
fn a_person_scrolls_a_list_and_not_past_its_ends() {
    let (scala, mut app) = list_app(&[]);
    assert_eq!(top(&app, 11), 50.0);
    scroll_down(&mut app, 10, 30.0);
    assert_eq!(top(&app, 11), 20.0);
    scroll_down(&mut app, 10, 1000.0);
    assert_eq!(top(&app, 11), -90.0);
    scroll_down(&mut app, 10, -1000.0);
    assert_eq!(top(&app, 11), 50.0);
    assert_eq!(scala.events(), [], "the scroll itself needs no listener");
    app.end();
}

/// Point 4 of the goal, for the scroll offset.
#[test]
fn a_list_keeps_its_scroll_offset() {
    let index = |value| ChildIndex::new(value).expect("a valid index");
    let changes: Vec<(&str, Vec<Command>, f32)> = vec![
        (
            "a sibling goes away",
            vec![Command::RemoveChild {
                parent: NodeId(1),
                child: NodeId(2),
            }],
            -30.0,
        ),
        (
            "the list moves",
            vec![Command::MoveChild {
                parent: NodeId(1),
                from: index(1),
                to: index(2),
            }],
            70.0,
        ),
        ("a container listens", vec![listen(1)], 20.0),
        ("the list listens", vec![listen_to(10, ALL_MOUSE)], 20.0),
        (
            "a row gets a hover style",
            vec![style_in(
                11,
                StyleState::Hover,
                vec![StyleProperty::Width(length(90.0))],
            )],
            20.0,
        ),
    ];
    for (what, change, expected) in changes {
        let (scala, mut app) = list_app(&[]);
        scroll_down(&mut app, 10, 30.0);
        send(&scala, &app, &change);
        assert_eq!(top(&app, 11), expected, "{what}");
        app.end();
    }
}

#[test]
fn a_list_has_its_scroll_offset_again_after_it_could_not_scroll() {
    let (scala, mut app) = list_app(&[]);
    scroll_down(&mut app, 10, 30.0);
    let overflow = |value| style(10, vec![StyleProperty::OverflowY(value)]);
    send(&scala, &app, &[overflow(Overflow::Hidden)]);
    assert_eq!(top(&app, 11), 50.0);
    send(&scala, &app, &[overflow(Overflow::Scroll)]);
    assert_eq!(top(&app, 11), 20.0);
    app.end();
}

#[test]
fn scroll_events_have_their_unit_and_wait_for_the_frame() {
    let (scala, mut app) = list_app(&[listen_to(10, &[EventKind::Scroll])]);
    let scroll = |delta| Event::Scroll {
        node: NodeId(10),
        position: at(50.0, 80.0),
        delta,
        modifiers: Default::default(),
    };
    scroll_down(&mut app, 10, 5.0);
    assert!(app.scroll(NodeId(10), Delta::Lines(point(1.0, -2.0))));
    assert_eq!(scala.events(), []);
    app.next_frame();
    let lines = |value| crate::protocol::Lines::new(value).expect("valid lines");
    assert_eq!(
        scala.events(),
        [
            scroll(ScrollDelta::InPixels {
                x: pixels(0.0),
                y: pixels(-5.0)
            }),
            scroll(ScrollDelta::InLines {
                x: lines(1.0),
                y: lines(-2.0)
            }),
        ]
    );
    assert_eq!(scala.batches(), [2]);
    app.end();
}

/// Point 4 of the goal, for the mouse over a node.
#[test]
fn a_node_keeps_the_hover_when_a_sibling_after_it_changes() {
    let (scala, app) = boxes_app(&[
        listen_to(2, &[EventKind::Hover]),
        style_in(
            2,
            StyleState::Hover,
            vec![StyleProperty::Width(length(150.0))],
        ),
    ]);
    app.move_to(1.0, 1.0);
    scala.forget();
    for change in [
        listen(1),
        listen(3),
        Command::RemoveChild {
            parent: NodeId(1),
            child: NodeId(3),
        },
    ] {
        send(&scala, &app, std::slice::from_ref(&change));
        assert_eq!(width(&app, 2), 150.0, "{change:?}");
    }
    assert_eq!(scala.events(), [], "no event says that the mouse left");
    app.end();
}

#[test]
fn the_layer_of_a_drawn_question_stops_the_mouse_and_the_scroll() {
    let (scala, mut app) = list_app(&[
        listen_to(10, ALL_MOUSE),
        style_in(
            2,
            StyleState::Hover,
            vec![StyleProperty::Width(length(150.0))],
        ),
        set_question(),
    ]);
    app.draw_questions_in_the_window();
    app.move_over(NodeId(10));
    app.next_frame();
    scala.forget();
    app.close_window();
    assert!(app.draws_a_question());
    // The layer is between the mouse and the list.
    assert_eq!(scala.events(), [hover(10, HoverEvent::Left)]);
    scala.forget();

    app.move_to(1.0, 1.0);
    assert_eq!(width(&app, 2), 100.0);
    app.move_over(NodeId(10));
    app.button_down(5.0, 80.0, Button::Left);
    app.button_up(5.0, 80.0, Button::Left);
    scroll_down(&mut app, 10, 30.0);
    app.next_frame();
    assert_eq!(top(&app, 11), 50.0);
    assert_eq!(scala.events(), []);
    app.end();
}
