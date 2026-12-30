//! Transitions and animations in a test window: the frames, the layout and the state of GPUI.
//! `motion_tests.rs` has the values over time.

use super::*;
use crate::protocol::{Animation, Easing, Millis, Repeat, Transition};

const BOX: u64 = 3;

fn millis(value: u32) -> Millis {
    Millis::new(value).expect("a valid time")
}

fn transition(id: u64) -> Command {
    Command::SetTransition {
        id: NodeId(id),
        transition: Some(Transition {
            duration: millis(100),
            easing: Easing::Linear,
        }),
    }
}

fn animation(id: u64, repeat: Repeat) -> Command {
    Command::SetAnimation {
        id: NodeId(id),
        animation: Some(Animation {
            from: vec![wide(0.0)],
            to: vec![wide(200.0)],
            duration: millis(100),
            easing: Easing::Linear,
            repeat,
        }),
    }
}

fn wide(value: f32) -> StyleProperty {
    StyleProperty::Width(length(value))
}

fn launch(commands: Vec<Command>) -> (Scala, TestApp) {
    let mut config = button_app();
    config.extend(commands);
    let scala = Scala::new(&config, no_reaction);
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    (scala, app)
}

fn send(scala: &Scala, app: &TestApp, commands: &[Command]) {
    (scala.shim.apply(&encode_commands(commands))).expect("the commands are valid");
    app.update(|cx| scala.shim.after_callback(cx));
}

fn width_of(app: &TestApp, id: u64) -> f32 {
    app.bounds(NodeId(id)).expect("the window shows it").2
}

/// The next frame, this time after the last one.
fn frame_after(app: &TestApp, time: u64) -> bool {
    app.advance(Duration::from_millis(time));
    app.next_frame()
}

#[test]
fn a_transition_draws_frames_until_the_value_arrives_with_no_event() {
    let (scala, app) = launch(vec![transition(BOX)]);
    assert!(!app.next_frame());
    send(&scala, &app, &[style(BOX, vec![wide(200.0)])]);
    assert_eq!(width_of(&app, BOX), 100.0);
    assert!(frame_after(&app, 50));
    assert_eq!(width_of(&app, BOX), 150.0);
    assert!(frame_after(&app, 50));
    assert_eq!(width_of(&app, BOX), 200.0);
    // The window does not draw any more.
    assert!(!frame_after(&app, 50));
    assert_eq!(scala.events(), []);
    app.end();
}

#[test]
fn an_animation_of_a_new_node_starts_in_its_first_frame() {
    let (scala, app) = launch(vec![]);
    app.advance(Duration::from_millis(1000));
    send(
        &scala,
        &app,
        &[
            create(4, NodeKind::Div),
            animation(4, Repeat::Once),
            insert(1, 2, 4),
        ],
    );
    assert_eq!(width_of(&app, 4), 0.0);
    assert!(frame_after(&app, 25));
    assert_eq!(width_of(&app, 4), 50.0);
    // Another change of the tree does not start it again.
    send(&scala, &app, &[text(2, "after")]);
    assert!(frame_after(&app, 25));
    assert_eq!(width_of(&app, 4), 100.0);
    assert!(frame_after(&app, 50));
    assert_eq!(width_of(&app, 4), 200.0);
    assert!(!app.next_frame());
    app.end();
}

#[test]
fn an_animation_that_repeats_stops_when_its_node_is_gone() {
    let (scala, app) = launch(vec![animation(BOX, Repeat::Loop)]);
    for _ in 0..10 {
        assert!(frame_after(&app, 70));
    }
    send(
        &scala,
        &app,
        &[
            Command::RemoveChild {
                parent: NodeId(1),
                child: NodeId(BOX),
            },
            Command::RemoveNode { id: NodeId(BOX) },
        ],
    );
    app.next_frame();
    assert!(!app.next_frame());
    app.end();
}

#[test]
fn a_press_stays_while_a_transition_comes_moves_and_goes() {
    let (scala, mut app) = launch(vec![]);
    app.press(NodeId(BOX));
    send(&scala, &app, &[transition(BOX)]);
    send(&scala, &app, &[style(BOX, vec![wide(200.0)])]);
    assert!(frame_after(&app, 50));
    let gone = Command::SetTransition {
        id: NodeId(BOX),
        transition: None,
    };
    send(&scala, &app, &[gone]);
    assert_eq!(width_of(&app, BOX), 200.0);
    app.release(NodeId(BOX));
    assert_eq!(scala.clicks(), [NodeId(BOX)]);
    app.end();
}

/// The rows come during the draw, after the other elements.
#[test]
fn a_value_in_a_row_of_a_virtual_list_moves() {
    let (scala, app) = launch(vec![
        create(10, NodeKind::VirtualList),
        style(10, vec![StyleProperty::Height(length(40.0))]),
        create(11, NodeKind::Div),
        create(12, NodeKind::Div),
        insert(11, 0, 12),
        insert(10, 0, 11),
        Command::SetRows {
            id: NodeId(10),
            count: RowCount::new(1).expect("a valid count"),
            height: AbsoluteLength::InPixels(pixels(20.0)),
            indexes: vec![RowIndex::new(0).expect("a valid index")],
        },
        insert(1, 2, 10),
        style(12, vec![wide(100.0), StyleProperty::Height(length(10.0))]),
        transition(12),
    ]);
    send(&scala, &app, &[style(12, vec![wide(200.0)])]);
    assert!(frame_after(&app, 50));
    assert_eq!(width_of(&app, 12), 150.0);
    assert!(frame_after(&app, 50));
    assert_eq!(width_of(&app, 12), 200.0);
    assert!(!app.next_frame());
    app.end();
}

#[test]
fn a_person_who_wants_no_movement_sees_the_new_value_at_once() {
    let (scala, app) = launch(vec![transition(BOX)]);
    app.update(|cx| cx.set_reduce_motion(true));
    send(&scala, &app, &[style(BOX, vec![wide(200.0)])]);
    assert_eq!(width_of(&app, BOX), 200.0);
    assert!(!app.next_frame());
    app.end();
}
