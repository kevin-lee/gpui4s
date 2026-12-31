use std::cell::Cell;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;

use gpui::Modifiers;

use super::*;
use crate::protocol::{
    AbsoluteLength, ChildIndex, ClickCount, ClickSource, Command, DefiniteLength, Display,
    EventKind, FlexDirection, Length, Listeners, NodeId, NodeKind, Pixels, Position, StyleProperty,
    StyleState, WindowRole, decode_events, encode_commands,
};
use crate::test_support::TestApp;

#[path = "action_tests.rs"]
mod actions;
#[path = "dialog_tests.rs"]
mod dialog;
#[path = "drag_tests.rs"]
mod drag;
#[path = "drawing_tests.rs"]
mod drawing;
#[path = "field_tests.rs"]
mod field;
#[path = "focus_tests.rs"]
mod focus;
#[path = "image_tests.rs"]
mod image;
#[path = "layer_tests.rs"]
mod layer;
#[path = "list_tests.rs"]
mod list;
#[path = "menu_tests.rs"]
mod menu;
#[path = "motion_window_tests.rs"]
mod motion;
#[path = "mouse_tests.rs"]
mod mouse;
#[path = "windows_tests.rs"]
mod windows;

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
    style_in(id, StyleState::Base, properties)
}

fn style_in(id: u64, state: StyleState, properties: Vec<StyleProperty>) -> Command {
    Command::SetStyle {
        id: NodeId(id),
        state,
        properties,
    }
}

fn listen(id: u64) -> Command {
    listen_to(id, &[EventKind::Click])
}

fn listen_to(id: u64, events: &[EventKind]) -> Command {
    Command::SetListeners {
        id: NodeId(id),
        events: Listeners::new(events),
    }
}

fn stop_listening(id: u64) -> Command {
    listen_to(id, &[])
}

fn open(window: u64, root: u64) -> Command {
    Command::OpenWindow {
        id: WindowId(window),
        role: if window == 1 {
            WindowRole::Main
        } else {
            WindowRole::Extra
        },
        options: crate::protocol::WindowOptions {
            title: format!("window {window}"),
            width: pixels(300.0),
            height: pixels(200.0),
            minimum: None,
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
    /// The requests that came while GPUI drew.
    requests: Rc<RefCell<Vec<Event>>>,
    events: Rc<RefCell<Vec<Event>>>,
    /// The number of events in each batch.
    batches: Rc<RefCell<Vec<usize>>>,
    ends: Rc<Cell<usize>>,
    /// The answers to the platform after `Terminate::Later`.
    replies: Rc<RefCell<Vec<bool>>>,
}

impl Scala {
    fn new(config: &[Command], react: Reaction) -> Self {
        Self::with_rows(config, react, |_request| Vec::new())
    }

    /// `answer` gives the commands for each request of a virtual list.
    fn with_rows(
        config: &[Command],
        react: Reaction,
        answer: impl Fn(&Event) -> Vec<Command> + 'static,
    ) -> Self {
        let requests: Rc<RefCell<Vec<Event>>> = Rc::default();
        let events: Rc<RefCell<Vec<Event>>> = Rc::default();
        let ends: Rc<Cell<usize>> = Rc::default();
        let replies: Rc<RefCell<Vec<bool>>> = Rc::default();
        let batches: Rc<RefCell<Vec<usize>>> = Rc::default();
        let shim = Rc::new_cyclic(|weak: &std::rc::Weak<Shim>| {
            let (weak, events, ends) = (weak.clone(), events.clone(), ends.clone());
            let batches = batches.clone();
            let replies = replies.clone();
            let (asked, app) = (requests.clone(), weak.clone());
            Shim {
                state: RefCell::default(),
                fields: RefCell::default(),
                on_event: Rc::new(move |bytes| {
                    let batch = decode_events(bytes).expect("the events are valid");
                    assert!(batch.skipped.is_empty());
                    batches.borrow_mut().push(batch.messages.len());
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
                on_wake: Rc::new(|| {}),
                on_request: Rc::new(move |bytes| {
                    let batch = decode_events(bytes).expect("the request is valid");
                    for request in batch.messages {
                        let commands = answer(&request);
                        asked.borrow_mut().push(request);
                        let shim = app.upgrade().expect("the app runs");
                        shim.apply(&encode_commands(&commands))
                            .expect("the rows are valid");
                    }
                }),
                on_app_end: Rc::new(move |_cx| ends.set(ends.get() + 1)),
                on_terminate_reply: Rc::new(move |ends| replies.borrow_mut().push(ends)),
                wake_signal: Arc::default(),
                file_chooser: OnceCell::new(),
            }
        });
        shim.apply(&encode_commands(config))
            .expect("the first batch is valid");
        Self {
            shim,
            requests,
            events,
            batches,
            ends,
            replies,
        }
    }

    /// Forgets the events until now.
    fn forget(&self) {
        self.events.borrow_mut().clear();
        self.batches.borrow_mut().clear();
    }

    fn batches(&self) -> Vec<usize> {
        self.batches.borrow().clone()
    }

    fn events(&self) -> Vec<Event> {
        self.events.borrow().clone()
    }

    /// The nodes that got a click.
    fn clicks(&self) -> Vec<NodeId> {
        self.events()
            .iter()
            .filter_map(|event| match event {
                Event::Click { node, .. } => Some(*node),
                _ => None,
            })
            .collect()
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

    let clicks = scala.clicks();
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

enum Step {
    Press(u64),
    Release(u64),
    Send(Command),
}

/// Does the steps in an app with 2 buttons, and gives the nodes that got a click. The button 3 is in
/// the container 5, the container 5 and the button 4 are in the container 1.
fn clicks_after(steps: Vec<Step>) -> Vec<NodeId> {
    let mut commands = two_buttons();
    commands.extend([
        Command::RemoveChild {
            parent: NodeId(1),
            child: NodeId(3),
        },
        create(5, NodeKind::Div),
        insert(5, 0, 3),
        insert(1, 1, 5),
    ]);
    let scala = Scala::new(&commands, no_reaction);
    let mut app = TestApp::launch(&scala.shim);
    for step in steps {
        match step {
            Step::Press(id) => assert!(app.press(NodeId(id))),
            Step::Release(id) => assert!(app.release(NodeId(id))),
            Step::Send(command) => send(&scala, &app, &[command]),
        }
    }
    let clicks = scala.clicks();
    app.end();
    clicks
}

#[test]
fn a_child_keeps_its_gpui_state_when_a_container_gets_a_listener() {
    for container in [1, 5] {
        let clicks = clicks_after(vec![
            Step::Press(3),
            Step::Send(listen(container)),
            Step::Release(3),
        ]);
        assert_eq!(clicks, [NodeId(3)], "the container {container}");
    }
}

#[test]
fn a_child_keeps_its_gpui_state_when_a_container_loses_its_listener() {
    for container in [1, 5] {
        let clicks = clicks_after(vec![
            Step::Send(listen(container)),
            Step::Press(3),
            Step::Send(stop_listening(container)),
            Step::Release(3),
        ]);
        assert_eq!(clicks, [NodeId(3)], "the container {container}");
    }
}

#[test]
fn a_node_that_lost_its_listener_sends_no_click() {
    let clicks = clicks_after(vec![
        Step::Send(stop_listening(3)),
        Step::Press(3),
        Step::Release(3),
        Step::Press(4),
        Step::Send(stop_listening(4)),
        Step::Release(4),
    ]);
    assert_eq!(clicks, []);
}

/// GPUI ends a press only on a node with a listener. Without the click tracking that stays, the node
/// would still be pressed when it gets its listener back.
#[test]
fn a_press_that_ended_without_a_listener_gives_no_later_click() {
    for (node, pressed) in [(3, 3), (1, 3)] {
        let clicks = clicks_after(vec![
            Step::Send(stop_listening(3)),
            Step::Send(listen(node)),
            Step::Press(pressed),
            Step::Send(stop_listening(node)),
            Step::Release(pressed),
            Step::Send(listen(node)),
            // No press on the node before this release.
            Step::Release(pressed),
        ]);
        assert_eq!(clicks, [], "the node {node}");
    }
}

#[test]
fn a_node_that_gets_its_listener_back_during_a_press_sends_the_click() {
    let clicks = clicks_after(vec![
        Step::Press(3),
        Step::Send(stop_listening(3)),
        Step::Send(listen(3)),
        Step::Release(3),
    ]);
    assert_eq!(clicks, [NodeId(3)]);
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
    // The extra window closes only when Scala closes it.
    let scala = Scala::new(&config, |event| match event {
        Event::WindowCloseRequested { id } => vec![Command::CloseWindow { id: *id }],
        _ => vec![],
    });
    let app = TestApp::launch(&scala.shim);
    assert_eq!(app.window_count(), 2);

    app.close_window();
    assert_eq!(scala.ends.get(), 0);
    app.close_window();

    assert_eq!(scala.ends.get(), 1);
    assert_eq!(scala.events().len(), 5);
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

/// The button app with a queue that other threads fill. `on_wake` shows the number of all results.
struct WakeApp {
    shim: Rc<Shim>,
    app: TestApp,
    queue: Arc<AtomicUsize>,
    handled: Rc<Cell<usize>>,
}

impl WakeApp {
    fn launch() -> Self {
        let queue: Arc<AtomicUsize> = Arc::default();
        let handled: Rc<Cell<usize>> = Rc::default();
        let ui_thread = std::thread::current().id();
        let shim = Rc::new_cyclic(|weak: &std::rc::Weak<Shim>| {
            let (weak, queue, handled) = (weak.clone(), queue.clone(), handled.clone());
            Shim {
                state: RefCell::default(),
                fields: RefCell::default(),
                on_event: Rc::new(|_bytes| {}),
                on_wake: Rc::new(move || {
                    assert_eq!(std::thread::current().id(), ui_thread);
                    handled.set(handled.get() + queue.swap(0, Ordering::SeqCst));
                    let batch = encode_commands(&[text(2, &handled.get().to_string())]);
                    let shim = weak.upgrade().expect("the app runs");
                    shim.apply(&batch).expect("the batch is valid");
                }),
                on_request: Rc::new(|_| {}),
                on_app_end: Rc::new(|_cx| {}),
                on_terminate_reply: Rc::new(|_ends| {}),
                wake_signal: Arc::default(),
                file_chooser: OnceCell::new(),
            }
        });
        shim.apply(&encode_commands(&button_app()))
            .expect("the first batch is valid");
        let app = TestApp::launch(&shim);
        Self {
            shim,
            app,
            queue,
            handled,
        }
    }

    /// The work of another thread: it puts `count` results into the queue, one after the other.
    fn worker(&self, count: usize) -> impl FnOnce() + Send + 'static {
        let (queue, signal) = (self.queue.clone(), self.shim.wake_signal().clone());
        move || {
            for _ in 0..count {
                queue.fetch_add(1, Ordering::SeqCst);
                signal.wake();
            }
        }
    }
}

const WAIT: Duration = Duration::from_secs(10);

#[test]
fn a_wake_from_another_thread_calls_on_wake_on_this_thread_and_draws_the_window_again() {
    let test = WakeApp::launch();
    assert_eq!(test.shim.drawn_texts(), ["before"]);

    let worker = std::thread::spawn(test.worker(1));
    assert!(test.app.run_until(|| test.handled.get() == 1, WAIT));

    worker.join().expect("the worker does not panic");
    assert_eq!(test.shim.drawn_texts(), ["1"]);
    assert_eq!(test.shim.wake_count(), 1);
    test.app.end();
}

#[test]
fn results_of_several_threads_are_not_lost() {
    let test = WakeApp::launch();

    let workers: Vec<_> = (0..8)
        .map(|_| std::thread::spawn(test.worker(5_000)))
        .collect();
    assert!(test.app.run_until(|| test.handled.get() == 40_000, WAIT));

    for worker in workers {
        worker.join().expect("the worker does not panic");
    }
    assert_eq!(test.shim.drawn_texts(), ["40000"]);
    test.app.end();
}

#[test]
fn results_that_arrive_while_this_thread_is_busy_need_one_call_of_on_wake() {
    let test = WakeApp::launch();

    let workers: Vec<_> = (0..8)
        .map(|_| std::thread::spawn(test.worker(1_000)))
        .collect();
    for worker in workers {
        worker.join().expect("the worker does not panic");
    }
    assert_eq!(test.handled.get(), 0);
    assert!(test.app.run_until(|| test.handled.get() == 8_000, WAIT));

    assert_eq!(test.shim.wake_count(), 1);
    test.app.end();
}

#[test]
fn a_wake_after_the_end_of_the_app_does_nothing() {
    let test = WakeApp::launch();
    assert!(test.app.close_window());

    std::thread::spawn(test.worker(1))
        .join()
        .expect("the wake does not panic");
    test.app.update(|_cx| {});
    assert_eq!(test.shim.wake_count(), 0);
    let worker = test.worker(1);
    test.app.end();

    // The GPUI app does not exist any more.
    std::thread::spawn(worker)
        .join()
        .expect("the wake does not panic");
    assert_eq!(test.shim.wake_count(), 0);
}

/// For example a quit from the Dock. The process ends soon after it.
#[test]
fn a_wake_after_a_quit_of_the_process_does_nothing() {
    let test = WakeApp::launch();
    test.app.quit();

    std::thread::spawn(test.worker(1))
        .join()
        .expect("the wake does not panic");
    test.app.update(|_cx| {});

    assert_eq!(test.shim.wake_count(), 0);
    test.app.end();
}

#[test]
fn run_until_stops_at_the_timeout() {
    let test = WakeApp::launch();

    assert!(!test.app.run_until(|| false, Duration::from_millis(5)));

    test.app.end();
}

const WORKING: &str = "work in progress";

fn set_question() -> Command {
    Command::SetCloseQuestion {
        question: crate::protocol::CloseQuestion {
            message: WORKING.to_owned(),
            detail: "detail".to_owned(),
            wait_label: "wait".to_owned(),
            quit_label: "quit".to_owned(),
        },
    }
}

/// The button app while work runs that a close must not lose.
fn working_app(react: Reaction) -> (Scala, TestApp) {
    let mut config = button_app();
    config.push(set_question());
    let scala = Scala::new(&config, react);
    let app = TestApp::launch(&scala.shim);
    (scala, app)
}

/// Changes the tree with no event, and shows it, as after a wake.
fn send(scala: &Scala, app: &TestApp, commands: &[Command]) {
    scala
        .shim
        .apply(&encode_commands(commands))
        .expect("the commands are valid");
    app.update(|cx| scala.shim.after_callback(cx));
}

fn open_question(app: &TestApp) -> Option<String> {
    app.question().map(|(message, _detail)| message)
}

#[test]
fn the_close_button_shows_the_question_one_time_and_the_window_stays_open() {
    let (scala, mut app) = working_app(no_reaction);

    assert!(!app.close_window());
    assert_eq!(
        app.question(),
        Some((WORKING.to_owned(), "detail".to_owned()))
    );
    assert!(!app.close_window());

    assert_eq!(app.window_count(), 1);
    assert_eq!(scala.events(), [OPENED]);
    // The app continues behind the question.
    send(&scala, &app, &[text(2, "behind")]);
    assert_eq!(scala.shim.drawn_texts(), ["behind"]);
    assert!(app.click(NodeId(3), Modifiers::none()));
    assert_eq!(scala.events().len(), 2);
    // Only one question was open.
    assert!(app.answer("wait"));
    assert_eq!(open_question(&app), None);
    app.end();
}

#[test]
fn quit_now_closes_the_window_and_ends_the_app() {
    let (scala, app) = working_app(no_reaction);
    app.close_window();

    assert!(app.answer("quit"));

    assert_eq!(scala.events(), [OPENED, CLOSED]);
    assert_eq!(scala.ends.get(), 1);
    assert!(scala.replies.borrow().is_empty());
    app.end();
}

#[test]
fn wait_sends_close_delayed_and_the_next_click_asks_again() {
    let (scala, app) = working_app(no_reaction);
    app.close_window();

    assert!(app.answer("wait"));

    assert_eq!(scala.events(), [OPENED, Event::CloseDelayed]);
    assert_eq!(app.window_count(), 1);
    assert!(!app.close_window());
    assert_eq!(open_question(&app), Some(WORKING.to_owned()));
    app.end();
}

#[test]
fn the_question_stays_open_when_the_work_ends_and_both_answers_still_work() {
    for (label, expected) in [("wait", Event::CloseDelayed), ("quit", CLOSED)] {
        let (scala, app) = working_app(no_reaction);
        app.close_window();

        send(&scala, &app, &[Command::ClearCloseQuestion]);

        assert_eq!(open_question(&app), Some(WORKING.to_owned()));
        assert!(app.answer(label));
        assert_eq!(scala.events(), [OPENED, expected]);
        app.end();
    }
}

#[test]
fn after_the_work_the_close_button_closes_with_no_question() {
    let (scala, app) = working_app(no_reaction);
    send(&scala, &app, &[Command::ClearCloseQuestion]);

    assert!(app.close_window());

    assert_eq!(open_question(&app), None);
    assert_eq!(scala.events(), [OPENED, CLOSED]);
    assert_eq!(scala.ends.get(), 1);
    app.end();
}

#[test]
fn ask_before_quit_from_inside_a_click_shows_the_question_one_time() {
    let (scala, mut app) = working_app(|event| match event {
        Event::Click { .. } => vec![Command::AskBeforeQuit],
        _ => vec![],
    });

    app.click(NodeId(3), Modifiers::none());
    app.click(NodeId(3), Modifiers::none());

    assert_eq!(open_question(&app), Some(WORKING.to_owned()));
    assert_eq!(app.window_count(), 1);
    assert!(app.answer("quit"));
    assert_eq!(open_question(&app), None);
    assert_eq!(scala.ends.get(), 1);
    app.end();
}

#[test]
fn quit_ends_the_app_at_once_also_while_the_question_is_open() {
    let (scala, app) = working_app(no_reaction);
    app.close_window();

    send(&scala, &app, &[Command::Quit]);

    assert_eq!(scala.events(), [OPENED, CLOSED]);
    assert_eq!(scala.ends.get(), 1);
    app.end();
}

#[test]
fn the_process_can_end_at_once_with_no_question() {
    let scala = Scala::new(&button_app(), no_reaction);
    // Before the launch, no window can show a question.
    assert_eq!(scala.shim.should_terminate(), Terminate::Now);
    let app = TestApp::launch(&scala.shim);

    assert_eq!(scala.shim.should_terminate(), Terminate::Now);

    assert_eq!(open_question(&app), None);
    app.end();
}

/// After "quit now", the platform ends the process, and GPUI then calls `app_quits`.
#[test]
fn the_end_of_the_process_waits_for_the_answer() {
    for (label, reply, events) in [
        ("quit", true, vec![OPENED]),
        ("wait", false, vec![OPENED, Event::CloseDelayed]),
    ] {
        let (scala, app) = working_app(no_reaction);

        assert_eq!(scala.shim.should_terminate(), Terminate::Later);
        assert_eq!(scala.shim.should_terminate(), Terminate::Later);
        assert!(scala.replies.borrow().is_empty());
        assert!(app.answer(label));

        assert_eq!(*scala.replies.borrow(), [reply]);
        assert_eq!(scala.events(), events);
        assert_eq!(app.window_count(), 1);
        assert_eq!(open_question(&app), None);
        assert_eq!(scala.ends.get(), 0);
        app.end();
    }
}

#[test]
fn a_quit_from_the_dock_uses_the_question_that_the_close_button_opened() {
    let (scala, app) = working_app(no_reaction);
    app.close_window();

    assert_eq!(scala.shim.should_terminate(), Terminate::Later);

    assert!(app.answer("quit"));
    assert_eq!(open_question(&app), None);
    assert_eq!(*scala.replies.borrow(), [true]);
    app.end();
}

/// The logout continues, because nothing can be lost any more.
#[test]
fn the_process_ends_after_wait_when_the_work_ended_before_the_answer() {
    let (scala, app) = working_app(no_reaction);
    assert_eq!(scala.shim.should_terminate(), Terminate::Later);
    send(&scala, &app, &[Command::ClearCloseQuestion]);

    assert!(app.answer("wait"));

    assert_eq!(*scala.replies.borrow(), [true]);
    assert_eq!(scala.events(), [OPENED]);
    app.end();
}

/// The platform waits in its own loop, so the reply must end it, and not `on_app_end`.
#[test]
fn an_app_that_ends_while_the_platform_waits_answers_the_platform() {
    let (scala, app) = working_app(no_reaction);
    assert_eq!(scala.shim.should_terminate(), Terminate::Later);

    send(&scala, &app, &[Command::Quit]);

    assert_eq!(*scala.replies.borrow(), [true]);
    assert_eq!(scala.ends.get(), 0);
    assert_eq!(scala.events(), [OPENED, CLOSED]);
    app.end();
}

#[test]
fn a_wake_from_another_thread_works_while_the_question_is_open() {
    let test = WakeApp::launch();
    test.shim
        .apply(&encode_commands(&[set_question()]))
        .expect("the command is valid");
    assert!(!test.app.close_window());

    let worker = std::thread::spawn(test.worker(1));
    assert!(test.app.run_until(|| test.handled.get() == 1, WAIT));

    worker.join().expect("the worker does not panic");
    assert_eq!(test.shim.drawn_texts(), ["1"]);
    assert_eq!(open_question(&test.app), Some(WORKING.to_owned()));
    test.app.end();
}

#[test]
fn the_question_brings_the_window_to_the_front() {
    let (scala, app) = working_app(no_reaction);
    app.deactivate();
    assert!(!app.is_active());

    assert_eq!(scala.shim.should_terminate(), Terminate::Later);
    app.update(|_cx| {});

    assert!(app.is_active());
    app.end();
}

/// For example a window that closes at this moment. A platform that waits for no answer would hang.
#[test]
fn the_process_can_end_when_the_window_cannot_show_the_question() {
    let (scala, app) = working_app(no_reaction);
    let handle = scala.shim.handles(|_| true)[0];

    app.update(|cx| {
        let _ = handle.update(cx, |_view, _window, _cx| {
            // GPUI takes the window out of the app during this function.
            let answer = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                scala.shim.should_terminate()
            }));
            assert_ne!(answer.ok(), Some(Terminate::Later));
        });
    });

    assert_eq!(open_question(&app), None);
    assert!(!scala.shim.state.borrow().terminating);
    app.end();
}

#[test]
fn a_batch_outside_a_callback_shows_after_show_soon() {
    let scala = Scala::new(&button_app(), no_reaction);
    // The app has no GPUI context yet, and the launch shows the change.
    scala.shim.show_soon();
    let app = TestApp::launch(&scala.shim);

    scala
        .shim
        .apply(&encode_commands(&[
            text(2, "after"),
            Command::SetWindowTitle {
                id: WindowId(1),
                title: "new title".to_owned(),
            },
        ]))
        .expect("the commands are valid");
    app.update(|_cx| {});
    assert_eq!(scala.shim.drawn_texts(), ["before"]);

    scala.shim.show_soon();
    app.update(|_cx| {});

    assert_eq!(scala.shim.drawn_texts(), ["after"]);
    assert_eq!(app.title(), Some("new title".to_owned()));
    app.end();
}

#[test]
fn quit_outside_a_callback_ends_the_app_after_show_soon() {
    let scala = Scala::new(&button_app(), no_reaction);
    let app = TestApp::launch(&scala.shim);

    scala
        .shim
        .apply(&encode_commands(&[Command::Quit]))
        .expect("the command is valid");
    scala.shim.show_soon();
    app.update(|_cx| {});

    assert_eq!(scala.events(), [OPENED, CLOSED]);
    assert_eq!(scala.ends.get(), 1);
    app.end();
}

#[test]
fn the_app_asks_before_a_close_only_while_a_question_is_set_and_the_app_runs() {
    let (scala, app) = working_app(no_reaction);
    assert!(scala.shim.asks_before_close());

    send(&scala, &app, &[Command::ClearCloseQuestion]);
    assert!(!scala.shim.asks_before_close());

    send(&scala, &app, &[set_question()]);
    assert!(scala.shim.asks_before_close());
    // The window is still open directly after this batch.
    scala
        .shim
        .apply(&encode_commands(&[Command::Quit]))
        .expect("the command is valid");
    assert!(!scala.shim.asks_before_close());
    app.end();
}

#[test]
fn an_app_does_not_ask_before_a_close_after_quit_now() {
    let (scala, app) = working_app(no_reaction);

    app.close_window();
    assert!(app.answer("quit"));

    assert_eq!(scala.ends.get(), 1);
    assert!(!scala.shim.asks_before_close());
    app.end();
}

/// The place of the button 3 in the window of `button_app`, with a question that GPUI draws.
fn app_with_drawn_question() -> (Scala, TestApp, f32, f32) {
    let (scala, app) = working_app(no_reaction);
    app.draw_questions_in_the_window();
    let (x, y, _, _) = app.bounds(NodeId(3)).expect("the button shows");
    app.click_at(x + 2.0, y + 2.0);
    assert_eq!(
        scala.events().len(),
        2,
        "the button works before the question"
    );
    app.close_window();
    assert!(app.draws_a_question());
    (scala, app, x + 2.0, y + 2.0)
}

#[test]
fn a_click_beside_a_drawn_question_does_not_reach_the_app() {
    let (scala, app, x, y) = app_with_drawn_question();

    app.click_at(x, y);

    assert_eq!(scala.events().len(), 2);
    assert!(app.draws_a_question());
    // The app still changes behind the question.
    send(&scala, &app, &[text(2, "behind")]);
    assert_eq!(scala.shim.drawn_texts(), ["behind"]);
    app.end();
}

#[test]
fn the_layer_of_a_drawn_question_changes_no_layout_and_goes_away_with_it() {
    let (scala, app, x, y) = app_with_drawn_question();
    let with_question = app.bounds(NodeId(3));
    assert_eq!(app.bounds(NodeId(1)), Some((0.0, 0.0, 300.0, 200.0)));

    // The first button, "wait", is in the middle of the window.
    app.click_at(150.0, 105.0);

    assert!(!app.draws_a_question());
    assert_eq!(scala.events().last(), Some(&Event::CloseDelayed));
    assert_eq!(app.bounds(NodeId(3)), with_question);
    app.click_at(x, y);
    assert_eq!(scala.events().len(), 4, "the button works again");
    app.end();
}

#[gpui::test]
fn a_failed_start_sends_the_reason_and_ends_the_app(cx: &mut gpui::TestAppContext) {
    let scala = Scala::new(&button_app(), no_reaction);
    let failure = StartFailure::FontNotLoaded {
        message: "not a font".to_owned(),
    };

    cx.update(|cx| scala.shim.start_failed(failure.clone(), cx));
    cx.run_until_parked();

    assert_eq!(
        scala.events(),
        [Event::StartFailed {
            failure: failure.clone()
        }]
    );
    assert_eq!(scala.shim.failure(), Some(failure));
    assert_eq!(scala.ends.get(), 1);
}
