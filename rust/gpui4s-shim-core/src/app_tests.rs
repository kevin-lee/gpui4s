use std::cell::Cell;

use gpui::Modifiers;

use super::*;
use crate::protocol::{
    AbsoluteLength, ChildIndex, ClickCount, ClickSource, Command, DefiniteLength, Display,
    EventKind, FlexDirection, Length, Listeners, NodeKind, Pixels, Position, StyleProperty,
    StyleState, decode_events, encode_commands,
};
use crate::test_support::TestApp;

fn pixels(value: f32) -> Pixels {
    Pixels::new(value).expect("valid pixels")
}

fn definite(value: f32) -> DefiniteLength {
    DefiniteLength::Absolute(AbsoluteLength::InPixels(pixels(value)))
}

fn length(value: f32) -> Length {
    Length::Definite(definite(value))
}

fn create(id: u64, kind: NodeKind) -> Command {
    Command::CreateNode {
        id: NodeId(id),
        kind,
    }
}

fn insert(parent: u64, at: u32, child: u64) -> Command {
    Command::InsertChild {
        parent: NodeId(parent),
        index: ChildIndex::new(at).expect("a valid index"),
        child: NodeId(child),
    }
}

fn text(id: u64, text: &str) -> Command {
    Command::SetText {
        id: NodeId(id),
        text: text.to_owned(),
    }
}

fn style(id: u64, properties: Vec<StyleProperty>) -> Command {
    Command::SetStyle {
        id: NodeId(id),
        state: StyleState::Base,
        properties,
    }
}

fn listen(id: u64) -> Command {
    Command::SetListeners {
        id: NodeId(id),
        events: Listeners::new(&[EventKind::Click]),
    }
}

fn open(window: u64, root: u64) -> Command {
    Command::OpenWindow {
        id: WindowId(window),
        options: crate::protocol::WindowOptions {
            title: format!("window {window}"),
            width: pixels(300.0),
            height: pixels(200.0),
        },
        root_node: NodeId(root),
    }
}

const OPENED: Event = Event::WindowOpened { id: WindowId(1) };
const CLOSED: Event = Event::WindowClosed { id: WindowId(1) };

/// The window 1 shows 1, a column with the text 2 and the button 3 of 100 x 50 pixels.
fn button_app() -> Vec<Command> {
    vec![
        create(1, NodeKind::Div),
        style(
            1,
            vec![
                StyleProperty::Display(Display::Flex),
                StyleProperty::FlexDirection(FlexDirection::Column),
            ],
        ),
        create(2, NodeKind::Text),
        text(2, "before"),
        insert(1, 0, 2),
        create(3, NodeKind::Div),
        style(
            3,
            vec![
                StyleProperty::Width(length(100.0)),
                StyleProperty::Height(length(50.0)),
            ],
        ),
        listen(3),
        insert(1, 1, 3),
        open(1, 1),
    ]
}

type Reaction = fn(&Event) -> Vec<Command>;

/// Plays the part of Scala: it records the events, and answers each one with a batch, from inside
/// the callback.
struct Scala {
    shim: Rc<Shim>,
    events: Rc<RefCell<Vec<Event>>>,
    ends: Rc<Cell<usize>>,
}

impl Scala {
    fn new(config: &[Command], react: Reaction) -> Self {
        let events: Rc<RefCell<Vec<Event>>> = Rc::default();
        let ends: Rc<Cell<usize>> = Rc::default();
        let shim = Rc::new_cyclic(|weak: &std::rc::Weak<Shim>| {
            let (weak, events, ends) = (weak.clone(), events.clone(), ends.clone());
            Shim {
                state: RefCell::default(),
                on_event: Rc::new(move |bytes| {
                    let batch = decode_events(bytes).expect("the events are valid");
                    assert!(batch.skipped.is_empty());
                    for event in batch.messages {
                        let commands = react(&event);
                        events.borrow_mut().push(event);
                        if !commands.is_empty() {
                            let shim = weak.upgrade().expect("the app runs");
                            shim.apply(&encode_commands(&commands))
                                .expect("the commands are valid");
                        }
                    }
                }),
                on_app_end: Rc::new(move |_cx| ends.set(ends.get() + 1)),
            }
        });
        shim.apply(&encode_commands(config))
            .expect("the first batch is valid");
        Self { shim, events, ends }
    }

    fn events(&self) -> Vec<Event> {
        self.events.borrow().clone()
    }
}

fn no_reaction(_event: &Event) -> Vec<Command> {
    Vec::new()
}

#[test]
fn the_app_opens_the_window_and_then_sends_window_opened() {
    let scala = Scala::new(&button_app(), no_reaction);
    assert_eq!(scala.events(), []);

    let app = TestApp::launch(&scala.shim);

    assert_eq!(scala.events(), [OPENED]);
    assert_eq!(app.window_count(), 1);
    assert_eq!(app.title(), Some("window 1".to_owned()));
    assert_eq!(scala.shim.drawn_texts(), ["before"]);
    // The root has no size, so GPUI makes it as large as the window.
    assert_eq!(app.bounds(NodeId(1)), Some((0.0, 0.0, 300.0, 200.0)));
    assert_eq!(scala.ends.get(), 0);
    app.end();
}

#[test]
fn a_click_on_a_node_with_a_listener_sends_the_event() {
    let scala = Scala::new(&button_app(), no_reaction);
    let mut app = TestApp::launch(&scala.shim);
    let (x, y, width, height) = app.bounds(NodeId(3)).expect("the button shows");
    assert_eq!((width, height), (100.0, 50.0));

    assert!(app.click(
        NodeId(3),
        Modifiers {
            shift: true,
            ..Default::default()
        }
    ));
    // The center of the root is not on the button.
    assert!(app.click(NodeId(1), Modifiers::none()));

    let click = Event::Click {
        node: NodeId(3),
        source: ClickSource::Mouse,
        position: Position {
            x: pixels(x + 50.0),
            y: pixels(y + 25.0),
        },
        modifiers: crate::protocol::Modifiers {
            shift: true,
            ..Default::default()
        },
        count: ClickCount::new(1).expect("a valid count"),
    };
    assert_eq!(scala.events(), [OPENED, click]);
    app.end();
}

#[test]
fn a_batch_from_inside_a_click_draws_the_window_again() {
    let scala = Scala::new(&button_app(), |event| match event {
        Event::Click { .. } => vec![
            text(2, "after"),
            style(3, vec![StyleProperty::Width(length(150.0))]),
        ],
        _ => vec![],
    });
    let mut app = TestApp::launch(&scala.shim);
    assert_eq!(scala.shim.drawn_texts(), ["before"]);

    app.click(NodeId(3), Modifiers::none());

    assert_eq!(scala.shim.drawn_texts(), ["after"]);
    assert_eq!(app.bounds(NodeId(3)).map(|bounds| bounds.2), Some(150.0));
    app.end();
}

/// The button app with the second button 4 under the button 3.
fn two_buttons() -> Vec<Command> {
    let mut commands = vec![
        create(4, NodeKind::Div),
        style(
            4,
            vec![
                StyleProperty::Width(length(100.0)),
                StyleProperty::Height(length(50.0)),
            ],
        ),
        listen(4),
    ];
    commands.extend(button_app());
    commands.push(insert(1, 2, 4));
    commands
}

/// Presses the button 3, applies the batch, and releases the mouse over the node `released`. It
/// gives the nodes that got a click.
fn clicks_when_changed_while_pressed(batch: &[Command], released: u64) -> Vec<NodeId> {
    let scala = Scala::new(&two_buttons(), no_reaction);
    let mut app = TestApp::launch(&scala.shim);
    let before = app.bounds(NodeId(3)).expect("the button shows");

    assert!(app.press(NodeId(3)));
    scala
        .shim
        .apply(&encode_commands(batch))
        .expect("the batch is valid");
    app.update(|cx| scala.shim.after_callback(cx));
    let after = app.bounds(NodeId(released)).expect("the node shows");
    assert_ne!(before.1, after.1);
    assert!(app.release(NodeId(released)));

    let clicks = scala
        .events()
        .iter()
        .filter_map(|event| match event {
            Event::Click { node, .. } => Some(*node),
            _ => None,
        })
        .collect();
    app.end();
    clicks
}

/// GPUI keeps the pressed button in the state of the element. The state belongs to the ID of the
/// element and not to its place.
#[test]
fn a_moved_node_keeps_its_gpui_state() {
    let index = |value| ChildIndex::new(value).expect("a valid index");
    let moved = Command::MoveChild {
        parent: NodeId(1),
        from: index(1),
        to: index(2),
    };

    assert_eq!(clicks_when_changed_while_pressed(&[moved], 3), [NodeId(3)]);
}

/// The same change without `MoveChild`: the button comes back at its new place with a new ID.
#[test]
fn a_node_that_was_created_again_has_no_gpui_state() {
    let created_again = [
        Command::RemoveChild {
            parent: NodeId(1),
            child: NodeId(3),
        },
        Command::RemoveNode { id: NodeId(3) },
        create(5, NodeKind::Div),
        style(
            5,
            vec![
                StyleProperty::Width(length(100.0)),
                StyleProperty::Height(length(50.0)),
            ],
        ),
        listen(5),
        insert(1, 2, 5),
    ];

    assert_eq!(clicks_when_changed_while_pressed(&created_again, 5), []);
}

#[test]
fn a_batch_from_inside_window_opened_draws_the_window_again() {
    let scala = Scala::new(&button_app(), |event| match event {
        Event::WindowOpened { .. } => vec![
            text(2, "opened"),
            Command::SetWindowTitle {
                id: WindowId(1),
                title: "new title".to_owned(),
            },
        ],
        _ => vec![],
    });

    let app = TestApp::launch(&scala.shim);

    assert_eq!(scala.shim.drawn_texts(), ["opened"]);
    assert_eq!(app.title(), Some("new title".to_owned()));
    app.end();
}

#[test]
fn a_click_on_a_listener_inside_a_listener_sends_2_events_with_the_inner_one_first() {
    let mut config = button_app();
    config.insert(0, create(4, NodeKind::Div));
    config.pop();
    config.extend([insert(4, 0, 1), listen(1), open(1, 4)]);
    let scala = Scala::new(&config, no_reaction);
    let mut app = TestApp::launch(&scala.shim);

    app.click(NodeId(3), Modifiers::none());

    let nodes: Vec<u64> = scala
        .events()
        .iter()
        .filter_map(|event| match event {
            Event::Click { node, .. } => Some(node.0),
            _ => None,
        })
        .collect();
    assert_eq!(nodes, [3, 1]);
    app.end();
}

#[test]
fn a_text_takes_its_size_from_an_element_above_its_parent() {
    let height = |size: f32| {
        let scala = Scala::new(
            &[
                create(1, NodeKind::Div),
                style(
                    1,
                    vec![StyleProperty::TextSize(AbsoluteLength::InPixels(pixels(
                        size,
                    )))],
                ),
                create(2, NodeKind::Div),
                create(3, NodeKind::Text),
                text(3, "text"),
                insert(1, 0, 2),
                insert(2, 0, 3),
                open(1, 1),
            ],
            no_reaction,
        );
        let app = TestApp::launch(&scala.shim);
        let height = app.bounds(NodeId(2)).expect("the node shows").3;
        app.end();
        height
    };

    let (small, large) = (height(10.0), height(40.0));
    assert!(small > 0.0);
    assert!((large / small - 4.0).abs() < 0.2, "{small} and {large}");
}

#[test]
fn the_layout_uses_the_style() {
    let scala = Scala::new(
        &[
            create(1, NodeKind::Div),
            style(
                1,
                vec![
                    StyleProperty::Display(Display::Flex),
                    StyleProperty::PaddingLeft(definite(5.0)),
                    StyleProperty::PaddingTop(definite(7.0)),
                    StyleProperty::ColumnGap(definite(9.0)),
                ],
            ),
            create(2, NodeKind::Div),
            create(3, NodeKind::Div),
            style(2, vec![StyleProperty::Width(length(20.0))]),
            style(
                3,
                vec![
                    StyleProperty::Width(length(30.0)),
                    StyleProperty::Height(length(40.0)),
                    StyleProperty::MarginTop(length(1.0)),
                ],
            ),
            insert(1, 0, 2),
            insert(1, 1, 3),
            open(1, 1),
        ],
        no_reaction,
    );
    let app = TestApp::launch(&scala.shim);

    assert_eq!(app.bounds(NodeId(3)), Some((34.0, 8.0, 30.0, 40.0)));
    app.end();
}

#[test]
fn closing_the_last_window_sends_window_closed_and_ends_the_app_one_time() {
    let scala = Scala::new(&button_app(), no_reaction);
    let app = TestApp::launch(&scala.shim);

    assert!(app.close_window());

    assert_eq!(scala.events(), [OPENED, CLOSED]);
    assert_eq!(scala.ends.get(), 1);
    app.end();
    assert_eq!(scala.events(), [OPENED, CLOSED]);
    assert_eq!(scala.ends.get(), 1);
}

#[test]
fn quit_and_close_window_from_inside_a_click_end_the_app() {
    let reactions: [Reaction; 2] = [
        |event| match event {
            Event::Click { .. } => vec![Command::Quit],
            _ => vec![],
        },
        |event| match event {
            Event::Click { .. } => vec![Command::CloseWindow { id: WindowId(1) }],
            _ => vec![],
        },
    ];
    for react in reactions {
        let scala = Scala::new(&button_app(), react);
        let mut app = TestApp::launch(&scala.shim);

        app.click(NodeId(3), Modifiers::none());

        assert_eq!(app.window_count(), 0);
        assert_eq!(scala.events().last(), Some(&CLOSED));
        assert_eq!(scala.ends.get(), 1);
        app.end();
    }
}

#[test]
fn quit_from_inside_window_opened_ends_the_app() {
    let scala = Scala::new(&button_app(), |event| match event {
        Event::WindowOpened { .. } => vec![Command::Quit],
        _ => vec![],
    });

    let app = TestApp::launch(&scala.shim);

    assert_eq!(app.window_count(), 0);
    assert_eq!(scala.events(), [OPENED, CLOSED]);
    assert_eq!(scala.ends.get(), 1);
    app.end();
}

#[test]
fn a_quit_of_the_process_sends_window_closed_and_does_not_end_the_loop_again() {
    let scala = Scala::new(&button_app(), no_reaction);
    let app = TestApp::launch(&scala.shim);

    app.quit();

    assert_eq!(scala.events(), [OPENED, CLOSED]);
    assert_eq!(scala.ends.get(), 0);
    app.end();
    assert_eq!(scala.events(), [OPENED, CLOSED]);
}

#[test]
fn an_app_with_2_windows_ends_after_the_last_one() {
    let mut config = button_app();
    config.extend([create(9, NodeKind::Div), open(2, 9)]);
    let scala = Scala::new(&config, no_reaction);
    let app = TestApp::launch(&scala.shim);
    assert_eq!(app.window_count(), 2);

    app.close_window();
    assert_eq!(scala.ends.get(), 0);
    app.close_window();

    assert_eq!(scala.ends.get(), 1);
    assert_eq!(scala.events().len(), 4);
    app.end();
}

#[test]
fn an_app_with_no_window_ends_at_once() {
    let mut closed = button_app();
    closed.push(Command::CloseWindow { id: WindowId(1) });
    let mut quit = button_app();
    quit.push(Command::Quit);
    for config in [vec![], closed, quit] {
        let scala = Scala::new(&config, no_reaction);

        let app = TestApp::launch(&scala.shim);

        assert_eq!(app.window_count(), 0);
        assert_eq!(scala.events(), []);
        assert_eq!(scala.ends.get(), 1);
        app.end();
    }
}

#[gpui::test]
fn a_window_that_does_not_open_sends_start_failed_and_ends_the_app(cx: &mut gpui::TestAppContext) {
    let scala = Scala::new(&button_app(), no_reaction);

    cx.update(|cx| {
        scala
            .shim
            .window_failed(WindowId(1), "no display".to_owned(), cx);
    });

    let failure = StartFailure::WindowNotOpened {
        id: WindowId(1),
        message: "no display".to_owned(),
    };
    assert_eq!(scala.shim.failure(), Some(failure.clone()));
    assert_eq!(scala.events(), [Event::StartFailed { failure }]);
}

/// A chain of `levels` elements with a text at the end. Each element has a listener and a style.
fn deep_app(levels: u64) -> Vec<Command> {
    let mut config = vec![];
    for id in 1..levels {
        config.push(create(id, NodeKind::Div));
        config.push(style(id, vec![StyleProperty::PaddingLeft(definite(1.0))]));
        config.push(listen(id));
    }
    config.extend([create(levels, NodeKind::Text), text(levels, "deep")]);
    config.extend((1..levels).map(|id| insert(id, 0, id + 1)));
    config.push(open(1, 1));
    config
}

#[test]
fn only_the_first_256_levels_show() {
    // The main thread of an app has 8 MB. A test thread has 2 MB.
    std::thread::Builder::new()
        .stack_size(8 * 1024 * 1024)
        .spawn(|| {
            for (levels, expected) in [(256, vec!["deep"]), (257, vec![]), (20_000, vec![])] {
                let scala = Scala::new(&deep_app(levels), no_reaction);
                let mut app = TestApp::launch(&scala.shim);

                assert_eq!(scala.shim.drawn_texts(), expected, "{levels} levels");
                assert!(app.click(NodeId(1), Modifiers::none()));
                app.end();
            }
        })
        .expect("the thread starts")
        .join()
        .expect("no stack overflow and no panic");
}
