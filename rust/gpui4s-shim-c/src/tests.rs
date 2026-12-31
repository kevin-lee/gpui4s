use gpui4s_shim_core::protocol::{
    AbsoluteLength, ChildIndex, Command, DefiniteLength, Event, EventKind, Length, Listeners,
    NodeId, NodeKind, Pixels, RowCount, RowIndex, StyleProperty, StyleState, WindowId,
    WindowOptions, WindowRole, decode_events, encode_commands,
};

use objc2_app_kit::NSApplicationTerminateReply;
use std::future::Future;
use std::sync::atomic::{AtomicUsize, Ordering};

use super::*;

/// Only one test uses it, because the tests run at the same time.
static RESULTS: AtomicUsize = AtomicUsize::new(0);

thread_local! {
    static EVENTS: RefCell<Vec<Event>> = const { RefCell::new(Vec::new()) };
    static REQUESTS: RefCell<Vec<Event>> = const { RefCell::new(Vec::new()) };
    /// The callback sends this batch for a click.
    static REPLY: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
    static REPLY_STATUS: Cell<i32> = const { Cell::new(-1) };
    static SHOWS_RESULTS: Cell<bool> = const { Cell::new(false) };
    static WAKE_STATUS: Cell<i32> = const { Cell::new(-1) };
}

unsafe extern "C" fn on_event(batch: *const u8, len: usize) {
    let bytes = unsafe { std::slice::from_raw_parts(batch, len) };
    let events = decode_events(bytes).expect("valid events").messages;
    let is_click = matches!(events.as_slice(), [Event::Click { .. }]);
    EVENTS.with_borrow_mut(|all| all.extend(events));
    if is_click {
        REPLY_STATUS.set(apply(&REPLY.take()));
    }
}

/// Shows the number of results in the window, as Scala does. The apps of the other tests can get
/// this call too, so it does nothing for them.
unsafe extern "C" fn on_wake() {
    if SHOWS_RESULTS.get() {
        let results = RESULTS.load(Ordering::SeqCst);
        WAKE_STATUS.set(apply(&set_text(&results.to_string())));
    }
}

/// Records the request, and gives the list 1 its first row, as Scala does.
unsafe extern "C" fn on_request(request: *const u8, len: usize) {
    let bytes = unsafe { std::slice::from_raw_parts(request, len) };
    let requests = decode_events(bytes).expect("a valid request").messages;
    REQUESTS.with_borrow_mut(|all| all.extend(requests));
    let row = [
        Command::CreateNode {
            id: NodeId(2),
            kind: NodeKind::Text,
        },
        Command::SetText {
            id: NodeId(2),
            text: "a row".to_owned(),
        },
        Command::InsertChild {
            parent: NodeId(1),
            index: ChildIndex::new(0).expect("a valid index"),
            child: NodeId(2),
        },
        one_row(vec![RowIndex::new(0).expect("a valid index")]),
    ];
    assert_eq!(apply(&encode_commands(&row)), G4S_OK);
}

/// The list 1 has one row of 20 pixels.
fn one_row(indexes: Vec<RowIndex>) -> Command {
    Command::SetRows {
        id: NodeId(1),
        count: RowCount::new(1).expect("a valid count"),
        height: AbsoluteLength::InPixels(Pixels::new(20.0).expect("valid pixels")),
        indexes,
    }
}

fn run(config: &[u8]) -> i32 {
    unsafe { g4s_run(config.as_ptr(), config.len()) }
}

fn start(config: &[u8]) -> i32 {
    unsafe { g4s_test_start(config.as_ptr(), config.len()) }
}

fn apply(batch: &[u8]) -> i32 {
    unsafe { g4s_apply(batch.as_ptr(), batch.len()) }
}

fn read(copy: unsafe extern "C" fn(*mut u8, usize) -> usize) -> Vec<u8> {
    let mut buffer = vec![0; unsafe { copy(std::ptr::null_mut(), 0) }];
    let len = unsafe { copy(buffer.as_mut_ptr(), buffer.len()) };
    assert_eq!(len, buffer.len());
    buffer
}

fn last_error() -> String {
    String::from_utf8(read(g4s_last_error)).expect("the error is UTF-8")
}

fn drawn_texts() -> String {
    String::from_utf8(read(g4s_test_drawn_texts)).expect("the texts are UTF-8")
}

fn set_text(text: &str) -> Vec<u8> {
    encode_commands(&[Command::SetText {
        id: NodeId(2),
        text: text.to_owned(),
    }])
}

/// A window with the button 1, which has the text 2.
fn button_app() -> Vec<u8> {
    let pixels = |value| Pixels::new(value).expect("valid pixels");
    let length = Length::Definite(DefiniteLength::Absolute(AbsoluteLength::InPixels(pixels(
        100.0,
    ))));
    encode_commands(&[
        Command::CreateNode {
            id: NodeId(1),
            kind: NodeKind::Div,
        },
        Command::SetStyle {
            id: NodeId(1),
            state: StyleState::Base,
            properties: vec![StyleProperty::Width(length), StyleProperty::Height(length)],
        },
        Command::SetListeners {
            id: NodeId(1),
            events: Listeners::new(&[EventKind::Click]),
        },
        Command::CreateNode {
            id: NodeId(2),
            kind: NodeKind::Text,
        },
        Command::SetText {
            id: NodeId(2),
            text: "before".to_owned(),
        },
        Command::InsertChild {
            parent: NodeId(1),
            index: ChildIndex::new(0).expect("a valid index"),
            child: NodeId(2),
        },
        Command::OpenWindow {
            id: WindowId(1),
            role: WindowRole::Main,
            options: WindowOptions {
                title: "test".to_owned(),
                width: pixels(300.0),
                height: pixels(200.0),
                minimum: None,
            },
            root_node: NodeId(1),
        },
    ])
}

const OPENED: Event = Event::WindowOpened { id: WindowId(1) };
const CLOSED: Event = Event::WindowClosed { id: WindowId(1) };

fn started() {
    assert_eq!(
        g4s_set_callbacks(Some(on_event), Some(on_wake), Some(on_request)),
        G4S_OK
    );
    assert_eq!(start(&button_app()), G4S_OK);
}

fn events() -> Vec<Event> {
    EVENTS.with_borrow(Clone::clone)
}

#[test]
fn the_status_codes_have_the_documented_values() {
    assert_eq!(
        [
            G4S_OK,
            G4S_ERR_PANIC,
            G4S_ERR_CALLBACKS_NOT_SET,
            G4S_ERR_INVALID_ARGUMENT,
            G4S_ERR_WINDOW_NOT_OPENED,
            G4S_ERR_ALREADY_STARTED,
            G4S_ERR_BATCH_REJECTED,
            G4S_ERR_NOT_RUNNING,
        ],
        [0, 1, 2, 3, 4, 5, 6, 7]
    );
    assert_eq!(g4s_protocol_version(), PROTOCOL_VERSION);
}

#[test]
fn guard_gives_the_status_of_the_body_or_of_a_panic() {
    assert_eq!(guard(|| Ok(())), G4S_OK);
    assert_eq!(
        guard(|| Err(Status::InvalidArgument)),
        G4S_ERR_INVALID_ARGUMENT
    );
    assert_eq!(guard(|| panic!("a panic inside the body")), G4S_ERR_PANIC);
    assert_eq!(g4s_test_panic(), G4S_ERR_PANIC);
}

#[test]
fn a_list_gets_its_rows_from_the_request_callback_during_the_draw() {
    assert_eq!(
        g4s_set_callbacks(Some(on_event), Some(on_wake), Some(on_request)),
        G4S_OK
    );
    let config = [
        Command::CreateNode {
            id: NodeId(1),
            kind: NodeKind::VirtualList,
        },
        one_row(Vec::new()),
        Command::OpenWindow {
            id: WindowId(1),
            role: WindowRole::Main,
            options: WindowOptions {
                title: "list".to_owned(),
                width: Pixels::new(300.0).expect("valid pixels"),
                height: Pixels::new(200.0).expect("valid pixels"),
                minimum: None,
            },
            root_node: NodeId(1),
        },
    ];
    assert_eq!(start(&encode_commands(&config)), G4S_OK);
    assert_eq!(drawn_texts(), "a row");
    let request = Event::RowsNeeded {
        node: NodeId(1),
        first: RowIndex::new(0).expect("a valid index"),
        count: RowCount::new(1).expect("a valid count"),
        keep: Vec::new(),
    };
    assert_eq!(REQUESTS.take(), [request]);
    assert_eq!(g4s_test_end(), G4S_OK);
}

#[test]
fn the_start_needs_the_callbacks() {
    assert_eq!(
        g4s_set_callbacks(None, Some(on_wake), Some(on_request)),
        G4S_ERR_INVALID_ARGUMENT
    );
    assert_eq!(
        g4s_set_callbacks(Some(on_event), None, Some(on_request)),
        G4S_ERR_INVALID_ARGUMENT
    );
    assert_eq!(
        g4s_set_callbacks(Some(on_event), Some(on_wake), None),
        G4S_ERR_INVALID_ARGUMENT
    );
    // `g4s_run` returns before it starts GPUI, so this test opens no window.
    assert_eq!(run(&button_app()), G4S_ERR_CALLBACKS_NOT_SET);
    assert_eq!(start(&button_app()), G4S_ERR_CALLBACKS_NOT_SET);
}

#[test]
fn a_null_pointer_is_valid_only_with_the_length_0() {
    assert_eq!(
        g4s_set_callbacks(Some(on_event), Some(on_wake), Some(on_request)),
        G4S_OK
    );
    let null = std::ptr::null();

    assert_eq!(unsafe { g4s_run(null, 1) }, G4S_ERR_INVALID_ARGUMENT);
    assert_eq!(unsafe { g4s_apply(null, 1) }, G4S_ERR_INVALID_ARGUMENT);
    // No bytes are not a batch.
    assert_eq!(unsafe { g4s_run(null, 0) }, G4S_ERR_BATCH_REJECTED);
}

#[test]
fn a_config_that_is_not_valid_starts_nothing_and_gives_the_reason() {
    assert_eq!(
        g4s_set_callbacks(Some(on_event), Some(on_wake), Some(on_request)),
        G4S_OK
    );

    assert_eq!(run(&set_text("a")), G4S_ERR_BATCH_REJECTED);

    assert_eq!(last_error(), "The node 2 does not exist");
    assert_eq!(apply(&set_text("a")), G4S_ERR_NOT_RUNNING);
    assert_eq!(events(), []);
}

#[test]
fn g4s_run_on_a_thread_that_is_not_the_main_thread_returns_the_panic_status() {
    // GPUI panics with "Mac platform not created on main thread" before it opens a window.
    // The test makes its own thread, so that it never runs on the main thread.
    let statuses = std::thread::spawn(|| {
        assert_eq!(
            g4s_set_callbacks(Some(on_event), Some(on_wake), Some(on_request)),
            G4S_OK
        );
        let first = run(&button_app());
        // The app does not run any more after a panic.
        assert_eq!(apply(&set_text("a")), G4S_ERR_NOT_RUNNING);
        (first, run(&button_app()))
    })
    .join();

    assert_eq!(
        statuses.ok(),
        Some((G4S_ERR_PANIC, G4S_ERR_ALREADY_STARTED))
    );
}

#[test]
fn the_window_opens_and_a_click_reaches_the_callback() {
    started();
    assert_eq!(events(), [OPENED]);
    assert_eq!(read(g4s_test_title), b"test");

    assert_eq!(g4s_test_click(1), G4S_OK);
    assert_eq!(g4s_test_click(99), G4S_ERR_INVALID_ARGUMENT);

    assert!(matches!(
        events().as_slice(),
        [
            OPENED,
            Event::Click {
                node: NodeId(1),
                ..
            }
        ]
    ));
    assert_eq!(g4s_test_end(), G4S_OK);
}

#[test]
fn g4s_apply_from_inside_the_callback_draws_the_window_again() {
    started();
    assert_eq!(drawn_texts(), "before");
    REPLY.set(set_text("after"));

    assert_eq!(g4s_test_click(1), G4S_OK);

    assert_eq!(REPLY_STATUS.get(), G4S_OK);
    assert_eq!(drawn_texts(), "after");
    assert_eq!(g4s_test_end(), G4S_OK);
}

#[test]
fn a_rejected_batch_changes_nothing_and_gives_the_reason() {
    started();
    let before = read(g4s_test_tree);
    let mut bad = vec![Command::SetText {
        id: NodeId(2),
        text: "changed".to_owned(),
    }];
    bad.push(Command::RemoveNode { id: NodeId(1) });
    REPLY.set(encode_commands(&bad));

    assert_eq!(g4s_test_click(1), G4S_OK);

    assert_eq!(REPLY_STATUS.get(), G4S_ERR_BATCH_REJECTED);
    assert_eq!(
        last_error(),
        "The node 1 has a parent, or a window shows it"
    );
    assert_eq!(read(g4s_test_tree), before);
    assert_eq!(drawn_texts(), "before");
    assert_eq!(g4s_test_end(), G4S_OK);
}

#[test]
fn a_small_buffer_gets_the_start_of_the_text_and_the_full_length() {
    LAST_ERROR.set("0123456789".to_owned());
    let mut buffer = [b'-'; 6];

    assert_eq!(unsafe { g4s_last_error(buffer.as_mut_ptr(), 4) }, 10);

    assert_eq!(&buffer, b"0123--");
}

#[test]
fn closing_the_window_and_quit_end_the_app() {
    started();
    assert_eq!(g4s_test_has_ended(), 0);
    assert_eq!(g4s_test_close_window(), G4S_OK);
    assert_eq!(events(), [OPENED, CLOSED]);
    assert_eq!(g4s_test_has_ended(), 1);
    assert_eq!(g4s_test_close_window(), G4S_ERR_INVALID_ARGUMENT);

    // The next start ends the earlier app.
    EVENTS.take();
    started();
    REPLY.set(encode_commands(&[Command::Quit]));
    assert_eq!(g4s_test_click(1), G4S_OK);
    assert_eq!(events().last(), Some(&CLOSED));
    assert_eq!(g4s_test_has_ended(), 1);
    assert_eq!(g4s_test_end(), G4S_OK);
}

#[test]
fn a_quit_of_the_process_sends_window_closed_first() {
    started();

    assert_eq!(g4s_test_quit(), G4S_OK);

    assert_eq!(events(), [OPENED, CLOSED]);
    assert_eq!(g4s_test_has_ended(), 0);
    assert_eq!(g4s_test_end(), G4S_OK);
}

#[test]
fn the_app_belongs_to_the_thread_that_started_it() {
    started();

    let status = std::thread::spawn(|| (apply(&set_text("a")), g4s_test_click(1))).join();

    assert_eq!(
        status.ok(),
        Some((G4S_ERR_NOT_RUNNING, G4S_ERR_NOT_RUNNING))
    );
    assert_eq!(events(), [OPENED]);
    assert_eq!(g4s_test_end(), G4S_OK);
}

/// Other tests can wake this app too, because `g4s_wake` wakes each running app. So this test does
/// not compare the number of wakes. The tests of `gpui4s-shim-core` do.
#[test]
fn g4s_wake_from_other_threads_calls_on_wake_and_draws_the_window_again() {
    started();
    SHOWS_RESULTS.set(true);

    let workers: Vec<_> = (0..4)
        .map(|_| {
            std::thread::spawn(|| {
                for _ in 0..100 {
                    RESULTS.fetch_add(1, Ordering::SeqCst);
                    g4s_wake();
                }
            })
        })
        .collect();
    for worker in workers {
        worker.join().expect("g4s_wake does not panic");
    }
    assert_eq!(g4s_test_wait_for_wakes(1, 10_000), G4S_OK);

    assert_eq!(WAKE_STATUS.get(), G4S_OK);
    assert_eq!(drawn_texts(), "400");
    assert!(g4s_test_wake_count() >= 1);
    assert_eq!(g4s_test_end(), G4S_OK);
}

#[test]
fn g4s_wake_before_the_start_and_after_the_end_does_nothing() {
    let wake_on_a_thread = || std::thread::spawn(|| g4s_wake()).join().is_ok();
    assert!(wake_on_a_thread());
    g4s_wake();
    started();
    assert_eq!(g4s_test_end(), G4S_OK);

    assert!(wake_on_a_thread());
    g4s_wake();

    assert_eq!(g4s_test_wake_count(), 0);
    assert_eq!(g4s_test_wait_for_wakes(1, 0), G4S_ERR_NOT_RUNNING);
}

#[test]
fn g4s_wake_reaches_an_app_only_while_it_runs() {
    assert_eq!(
        g4s_set_callbacks(Some(on_event), Some(on_wake), Some(on_request)),
        G4S_OK
    );
    let shim = new_shim(&button_app(), Rc::new(|_cx| {}), Rc::new(|_ends| {}))
        .expect("a valid first batch");
    let is_registered = || {
        with_wake_signals(|signals| {
            signals
                .iter()
                .any(|signal| Arc::ptr_eq(signal, shim.wake_signal()))
        })
    };
    assert!(!is_registered());

    let running = Running::start(&shim);
    assert!(is_registered());
    drop(running);

    assert!(!is_registered());
    // The signal ended too, so `next` does not wait.
    let mut next = std::pin::pin!(shim.wake_signal().next());
    let mut cx = std::task::Context::from_waker(std::task::Waker::noop());
    assert_eq!(next.as_mut().poll(&mut cx), std::task::Poll::Ready(false));
}

fn answer(label: &str) -> i32 {
    unsafe { g4s_test_answer(label.as_ptr(), label.len()) }
}

fn started_with_question() {
    started();
    let question = gpui4s_shim_core::protocol::CloseQuestion {
        message: "working".to_owned(),
        detail: "detail".to_owned(),
        wait_label: "wait".to_owned(),
        quit_label: "quit".to_owned(),
    };
    let batch = encode_commands(&[Command::SetCloseQuestion { question }]);
    assert_eq!(apply(&batch), G4S_OK);
}

#[test]
fn the_question_refuses_the_close_button_until_the_answer() {
    started_with_question();
    assert_eq!(read(g4s_test_question), b"");
    assert_eq!(answer("wait"), G4S_ERR_INVALID_ARGUMENT);

    assert_eq!(g4s_test_close_window(), G4S_ERR_INVALID_ARGUMENT);
    assert_eq!(read(g4s_test_question), b"working");
    assert_eq!(answer("wait"), G4S_OK);
    assert_eq!(events(), [OPENED, Event::CloseDelayed]);
    assert_eq!(g4s_test_has_ended(), 0);

    assert_eq!(g4s_test_close_window(), G4S_ERR_INVALID_ARGUMENT);
    assert_eq!(answer("quit"), G4S_OK);
    assert_eq!(events().last(), Some(&CLOSED));
    assert_eq!(g4s_test_has_ended(), 1);
    assert_eq!(g4s_test_end(), G4S_OK);
}

/// For a quit from the Dock, the process ends and `g4s_run` does not return.
#[test]
fn a_quit_from_the_dock_waits_for_the_answer_only_with_a_question() {
    started();
    assert_eq!(g4s_test_dock_quit(), G4S_OK);
    assert_eq!(events(), [OPENED, CLOSED]);

    EVENTS.take();
    started_with_question();
    assert_eq!(g4s_test_dock_quit(), G4S_ERR_INVALID_ARGUMENT);
    assert_eq!(answer("wait"), G4S_OK);
    assert_eq!(events(), [OPENED, Event::CloseDelayed]);
    assert_eq!(g4s_test_dock_quit(), G4S_ERR_INVALID_ARGUMENT);
    assert_eq!(answer("quit"), G4S_OK);
    assert_eq!(events(), [OPENED, Event::CloseDelayed, CLOSED]);
    assert_eq!(g4s_test_has_ended(), 0);
    assert_eq!(g4s_test_end(), G4S_OK);
}

#[test]
fn the_delegate_tells_appkit_to_wait_only_with_a_question() {
    let ask_delegate = || {
        let sender = std::ptr::null_mut();
        let selector = objc2::sel!(applicationShouldTerminate:);
        terminate::should_terminate(sender, selector, sender)
    };
    started();
    assert_eq!(
        ask_delegate(),
        NSApplicationTerminateReply::TerminateNow,
        "no work"
    );
    started_with_question();

    assert_eq!(
        ask_delegate(),
        NSApplicationTerminateReply::TerminateLater,
        "work"
    );

    assert_eq!(read(g4s_test_question), b"working");
    assert_eq!(g4s_test_end(), G4S_OK);
}
