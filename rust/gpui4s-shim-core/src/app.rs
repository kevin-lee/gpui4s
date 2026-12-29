//! Runs an app: it keeps the retained tree, shows it in GPUI windows, and sends events to Scala.
//!
//! Rules of the design (sections 3.3 and 4.3) that this file follows:
//!
//! - [`Shim::apply`] changes only the state of the shim. It needs no GPUI context, so Scala can
//!   call it from inside an event callback, where GPUI lends its context to the shim.
//! - After each event, the shim draws the changed windows again and does the window tasks, because
//!   it has the GPUI context there.
//! - The shim holds no borrow of its state while it calls Scala.
//!
//! Mouse moves and scroll events can come many times in one frame. GPUI calls a Rust listener for each
//! one, and draws one time. The shim does the same for Scala: it keeps these events, and sends all of
//! them as one batch directly before GPUI draws. Scala runs `update` for each, and `view` one time.
//! Each other event sends the waiting ones first, so the order stays the same.
//!
//! The question before a close: Scala sets it while work runs that must not be lost. So the shim can
//! answer the close button at once, with no call to Scala. The question is a dialog of the platform
//! that does not block, so the app continues behind it. GPUI cannot close the dialog from code, so it
//! stays open until a person answers, also when the work ends before that.

use std::cell::RefCell;
use std::rc::Rc;
use std::sync::Arc;

use gpui::{
    AnyWindowHandle, App, AsyncApp, Bounds, Context, EntityId, IntoElement, PromptButton,
    PromptLevel, Render, TitlebarOptions, Window, WindowBounds, WindowHandle, WindowOptions, div,
    prelude::*, px, size,
};

use crate::OnAppEnd;
use crate::element::{Drawn, EventSink, InputLayer, MAX_DRAWN_LEVELS, build_root};
use crate::protocol::{Event, StartFailure, WindowId, encode_events};
use crate::tree::{BatchError, RetainedTree, WindowTask};
use crate::wake::WakeSignal;

/// The function that gets each batch of events. It must not panic.
pub type OnEvent = Rc<dyn Fn(&[u8])>;

/// The function that the shim calls after another thread finished work. It must not panic.
pub type OnWake = Rc<dyn Fn()>;

/// The function that tells the platform if the process can end, after [`Terminate::Later`]. The shim
/// calls it with no GPUI context, because the platform can call GPUI from inside it.
pub type OnTerminateReply = Rc<dyn Fn(bool)>;

/// The answer to a platform that wants to end the process.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Terminate {
    Now,
    /// A person must answer first. The shim then calls [`OnTerminateReply`] one time.
    Later,
}

/// The place of the button "quit now" in the question. The other button is "wait".
const QUIT_NOW: usize = 1;

struct OpenWindow {
    id: WindowId,
    handle: AnyWindowHandle,
    view: EntityId,
}

#[derive(Default)]
struct State {
    tree: RetainedTree,
    /// A batch changed the tree, and the windows do not show it yet.
    redraw: bool,
    /// The window commands that wait for a GPUI context.
    tasks: Vec<WindowTask>,
    windows: Vec<OpenWindow>,
    /// The mouse moves and the scroll events that wait for the next frame.
    waiting: Vec<Event>,
    /// The number of windows that GPUI opens now.
    opening: usize,
    ended: bool,
    /// The question before a close is open.
    asking: bool,
    /// The platform waits for the answer to [`Terminate::Later`].
    terminating: bool,
    /// Calls GPUI from [`Shim::should_terminate`], where the platform gives no context.
    gpui: Option<AsyncApp>,
    failure: Option<StartFailure>,
    #[cfg(any(test, feature = "drawn-texts"))]
    drawn_texts: Vec<String>,
    #[cfg(any(test, feature = "test-support"))]
    wake_count: u32,
}

/// One running app. All functions run on the User Interface (UI) thread.
pub struct Shim {
    state: RefCell<State>,
    on_event: OnEvent,
    on_wake: OnWake,
    on_app_end: OnAppEnd,
    on_terminate_reply: OnTerminateReply,
    wake_signal: Arc<WakeSignal>,
}

impl Shim {
    /// `on_app_end` gets the GPUI context one time, when the app has no window left. The front end
    /// must end the event loop there, in the way of its platform.
    pub fn new(
        on_event: OnEvent,
        on_wake: OnWake,
        on_app_end: OnAppEnd,
        on_terminate_reply: OnTerminateReply,
    ) -> Rc<Self> {
        Rc::new(Self {
            state: RefCell::default(),
            on_event,
            on_wake,
            on_app_end,
            on_terminate_reply,
            wake_signal: Arc::new(WakeSignal::new()),
        })
    }

    /// Applies a batch of commands. A batch with an error changes nothing.
    ///
    /// The windows change after the event callback that Scala is in, or after the next one.
    pub fn apply(&self, batch: &[u8]) -> Result<(), BatchError> {
        let mut state = self.state.borrow_mut();
        let changes = state.tree.apply_batch(batch)?;
        state.redraw |= changes.redraw;
        state.tasks.extend(changes.tasks);
        Ok(())
    }

    /// Shows soon what Scala changed outside a callback. The front end calls it after
    /// [`Shim::apply`] when Scala does not wait for a callback, as in a browser.
    ///
    /// It does nothing before [`Shim::launch`], which shows the first tree. Inside a callback it is
    /// not necessary, and the task then finds nothing to do.
    pub fn show_soon(self: &Rc<Self>) {
        let gpui = {
            let state = self.state.borrow();
            let changed = state.redraw || !state.tasks.is_empty();
            state.gpui.clone().filter(|_| changed)
        };
        if let Some(gpui) = gpui {
            let shim = self.clone();
            gpui.spawn(async move |cx| cx.update(|cx| shim.after_callback(cx)))
                .detach();
        }
    }

    /// If a person must answer the question before the app closes.
    pub fn asks_before_close(&self) -> bool {
        let state = self.state.borrow();
        !state.ended && !state.tree.has_quit() && state.tree.close_question().is_some()
    }

    /// Tells Scala that the app has nothing to show, and ends the app. The front end calls it in
    /// place of [`Shim::launch`] when its platform cannot start the app.
    pub fn start_failed(self: &Rc<Self>, failure: StartFailure, cx: &mut App) {
        {
            let mut state = self.state.borrow_mut();
            state.failure = Some(failure.clone());
            if state.gpui.is_none() {
                // The app was not launched, so the windows of the first batch must not open now.
                state.tasks.clear();
            }
        }
        self.send(Event::StartFailed { failure }, cx);
        self.end_later(cx);
    }

    /// Other threads use it to wake this app. The front end must call `WakeSignal::end` before the
    /// GPUI app goes away.
    pub fn wake_signal(&self) -> &Arc<WakeSignal> {
        &self.wake_signal
    }

    /// Why a window did not open, if that happened.
    pub fn failure(&self) -> Option<StartFailure> {
        self.state.borrow().failure.clone()
    }

    /// Opens the windows of the first batch. GPUI calls it when the app is ready.
    pub fn launch(self: &Rc<Self>, cx: &mut App) {
        self.state.borrow_mut().gpui = Some(cx.to_async());
        cx.on_window_closed({
            let shim = self.clone();
            move |cx, id| shim.window_closed(id, cx)
        })
        .detach();
        // GPUI calls it before the process ends, for example for a quit from the Dock. It does not
        // call `on_window_closed` then.
        cx.on_app_quit({
            let shim = self.clone();
            move |cx| {
                shim.app_quits(cx);
                std::future::ready(())
            }
        })
        .detach();
        // GPUI calls this function outside `App::update`, so it runs no deferred function after it.
        // A task of the event loop has `App::update`.
        let shim = self.clone();
        cx.spawn(async move |cx| {
            cx.update(|cx| {
                shim.after_callback(cx);
                shim.end_later(cx);
            });
        })
        .detach();
        let shim = self.clone();
        cx.spawn(async move |cx| {
            while shim.wake_signal.next().await {
                cx.update(|cx| shim.woken(cx));
            }
        })
        .detach();
    }

    fn woken(self: &Rc<Self>, cx: &mut App) {
        #[cfg(any(test, feature = "test-support"))]
        {
            self.state.borrow_mut().wake_count += 1;
        }
        // They came before the work was done, and Scala can remove their nodes now.
        self.send_waiting(cx);
        (self.on_wake)();
        self.after_callback(cx);
    }

    fn send(self: &Rc<Self>, event: Event, cx: &mut App) {
        let mut events = self.take_waiting();
        events.push(event);
        (self.on_event)(&encode_events(&events));
        self.after_callback(cx);
    }

    fn send_waiting(self: &Rc<Self>, cx: &mut App) {
        let events = self.take_waiting();
        if !events.is_empty() {
            (self.on_event)(&encode_events(&events));
            self.after_callback(cx);
        }
    }

    /// In a browser, Scala can change the tree at each time. So a node can be gone, or can have no
    /// listener any more, and then Scala has no handler for the event.
    fn take_waiting(&self) -> Vec<Event> {
        let mut state = self.state.borrow_mut();
        let mut events = std::mem::take(&mut state.waiting);
        events.retain(|event| {
            event
                .target()
                .is_none_or(|(node, kind)| state.tree.listens(node, kind))
        });
        events
    }

    /// Keeps an event until the next frame. When the window closes before that, `WindowClosed` sends
    /// it.
    fn send_with_next_frame(self: &Rc<Self>, event: Event, window: &Window) {
        let is_first = {
            let waiting = &mut self.state.borrow_mut().waiting;
            waiting.push(event);
            waiting.len() == 1
        };
        if is_first {
            let shim = self.clone();
            window.on_next_frame(move |_window, cx| shim.send_waiting(cx));
        }
    }

    /// Shows what Scala changed during a callback.
    fn after_callback(self: &Rc<Self>, cx: &mut App) {
        let (views, tasks) = {
            let mut state = self.state.borrow_mut();
            let views: Vec<EntityId> = if std::mem::take(&mut state.redraw) {
                state.windows.iter().map(|window| window.view).collect()
            } else {
                Vec::new()
            };
            (views, std::mem::take(&mut state.tasks))
        };
        for view in views {
            cx.notify(view);
        }
        if !tasks.is_empty() {
            let shim = self.clone();
            // GPUI takes a window out of the app while the window handles an event. The deferred
            // function runs after GPUI put it back, so it can also close that window.
            cx.defer(move |cx| {
                for task in tasks {
                    shim.run_task(task, cx);
                }
                shim.end_without_windows(cx);
            });
        }
    }

    fn handles(&self, accepts: impl Fn(&OpenWindow) -> bool) -> Vec<AnyWindowHandle> {
        self.state
            .borrow()
            .windows
            .iter()
            .filter(|window| accepts(window))
            .map(|window| window.handle)
            .collect()
    }

    fn run_task(self: &Rc<Self>, task: WindowTask, cx: &mut App) {
        match task {
            WindowTask::Open { id } => self.open(id, cx),
            WindowTask::Close { id } => close(self.handles(|window| window.id == id), cx),
            WindowTask::SetTitle { id, title } => {
                set_title(self.handles(|window| window.id == id), &title, cx);
            }
            WindowTask::Quit => close(self.handles(|_| true), cx),
            WindowTask::Ask => {
                if let Some(window) = self.handles(|_| true).first() {
                    let _ = window.update(cx, |_view, window, cx| self.ask(window, cx));
                }
            }
        }
    }

    fn has_question(&self) -> bool {
        self.state.borrow().tree.close_question().is_some()
    }

    /// The answer to the close button.
    fn should_close(self: &Rc<Self>, window: &mut Window, cx: &mut App) -> bool {
        let closes = !self.has_question();
        if !closes {
            self.ask(window, cx);
        }
        closes
    }

    /// Shows the question. It does nothing while the question is open, or when no question is set.
    fn ask(self: &Rc<Self>, window: &mut Window, cx: &mut App) {
        let question = {
            let mut state = self.state.borrow_mut();
            let question = state.tree.close_question().filter(|_| !state.asking);
            let question = question.cloned();
            state.asking |= question.is_some();
            question
        };
        let Some(question) = question else { return };
        // After a quit from the Dock, other windows can cover this one, or it can be minimized.
        cx.activate(true);
        window.activate_window();
        // The first button gets the Return key on macOS, so it is the one that loses nothing.
        let answer = window.prompt(
            PromptLevel::Warning,
            &question.message,
            Some(&question.detail),
            &[
                PromptButton::ok(question.wait_label),
                PromptButton::new(question.quit_label),
            ],
            cx,
        );
        let shim = self.clone();
        cx.spawn(async move |cx| {
            let answer = answer.await;
            cx.update(|cx| shim.answered(answer.ok(), cx));
        })
        .detach();
    }

    /// `answer` is the place of the button. It is `None` when the window went away with the question.
    fn answered(self: &Rc<Self>, answer: Option<usize>, cx: &mut App) {
        {
            let mut state = self.state.borrow_mut();
            state.asking = false;
            // The layer behind a question that GPUI drew must go away.
            state.redraw = true;
        }
        let terminating = self.state.borrow().terminating;
        match answer {
            None => self.after_callback(cx),
            Some(QUIT_NOW) if terminating => self.reply_to_terminate(true, cx),
            Some(QUIT_NOW) => close(self.handles(|_| true), cx),
            // The work ended while the question was open.
            Some(_) if terminating && !self.has_question() => self.reply_to_terminate(true, cx),
            Some(_) => {
                if terminating {
                    self.reply_to_terminate(false, cx);
                }
                self.send(Event::CloseDelayed, cx);
            }
        }
    }

    /// The platform wants to end the process, for example for a quit from the Dock or a logout. The
    /// front end calls it outside a GPUI context.
    pub fn should_terminate(self: &Rc<Self>) -> Terminate {
        let gpui = self.state.borrow().gpui.clone();
        let window = self.handles(|_| true).first().copied();
        match (gpui, window) {
            (Some(mut gpui), Some(window)) if self.has_question() => {
                let _ = window.update(&mut gpui, |_view, window, cx| self.ask(window, cx));
                let mut state = self.state.borrow_mut();
                // Without an open question, nobody would answer the platform.
                state.terminating = state.asking;
                if state.asking {
                    Terminate::Later
                } else {
                    Terminate::Now
                }
            }
            _ => Terminate::Now,
        }
    }

    /// A task of the event loop has no GPUI context while it does not call `update`.
    fn reply_to_terminate(self: &Rc<Self>, ends: bool, cx: &mut App) {
        self.state.borrow_mut().terminating = false;
        let shim = self.clone();
        cx.spawn(async move |_cx| (shim.on_terminate_reply)(ends))
            .detach();
    }

    fn open(self: &Rc<Self>, id: WindowId, cx: &mut App) {
        let node = self.state.borrow().tree.window(id).cloned();
        // A later command of the same batch closed the window.
        let Some(node) = node else { return };

        let content = size(
            px(node.options.width.value()),
            px(node.options.height.value()),
        );
        let options = WindowOptions {
            window_bounds: Some(WindowBounds::Windowed(Bounds::centered(None, content, cx))),
            titlebar: Some(TitlebarOptions {
                title: Some(node.options.title.into()),
                ..Default::default()
            }),
            ..Default::default()
        };
        self.state.borrow_mut().opening += 1;
        let window = cx.open_window(options, {
            let shim = self.clone();
            move |window, cx| {
                window.on_window_should_close(cx, {
                    let shim = shim.clone();
                    move |window, cx| shim.should_close(window, cx)
                });
                cx.new(|_cx| RootView {
                    shim,
                    window: id,
                    too_deep: false,
                })
            }
        });
        let shim = self.clone();
        cx.spawn(async move |cx| {
            let window = window.await;
            cx.update(|cx| {
                shim.state.borrow_mut().opening -= 1;
                match window {
                    Ok(handle) => shim.window_opened(id, handle, cx),
                    Err(error) => shim.window_failed(id, format!("{error:#}"), cx),
                }
            });
        })
        .detach();
    }

    fn window_opened(self: &Rc<Self>, id: WindowId, handle: WindowHandle<RootView>, cx: &mut App) {
        let title = {
            let state = self.state.borrow();
            state
                .tree
                .window(id)
                .filter(|_| !state.tree.has_quit())
                .map(|window| window.options.title.clone())
        };
        let view = handle.update(cx, |_view, window, cx| {
            match &title {
                Some(title) => window.set_window_title(title),
                // Scala closed the window or quit while GPUI opened it. Scala does not know that
                // it opened, so it gets no event.
                None => window.remove_window(),
            }
            cx.entity_id()
        });
        if let (Ok(view), Some(_)) = (view, title) {
            {
                let mut state = self.state.borrow_mut();
                state.windows.push(OpenWindow {
                    id,
                    handle: handle.into(),
                    view,
                });
                // A batch can have changed the tree after GPUI drew the window.
                state.redraw = true;
            }
            // macOS does not bring an app to the front that has no window.
            cx.activate(true);
            self.send(Event::WindowOpened { id }, cx);
        }
    }

    fn window_failed(self: &Rc<Self>, id: WindowId, message: String, cx: &mut App) {
        self.start_failed(StartFailure::WindowNotOpened { id, message }, cx);
    }

    fn window_closed(self: &Rc<Self>, id: gpui::WindowId, cx: &mut App) {
        let closed = {
            let mut state = self.state.borrow_mut();
            let at = state
                .windows
                .iter()
                .position(|window| window.handle.window_id() == id);
            at.map(|at| state.windows.remove(at).id)
        };
        if let Some(id) = closed {
            self.send(Event::WindowClosed { id }, cx);
        }
        self.end_later(cx);
    }

    /// The process ends after this function, so it is the last chance to tell Scala.
    fn app_quits(self: &Rc<Self>, cx: &mut App) {
        let windows = {
            let mut state = self.state.borrow_mut();
            state.ended = true;
            std::mem::take(&mut state.windows)
        };
        self.wake_signal.end();
        for window in windows {
            self.send(Event::WindowClosed { id: window.id }, cx);
        }
    }

    /// Checks for the end after the tasks that wait now, because one of them can open a window.
    fn end_later(self: &Rc<Self>, cx: &mut App) {
        let shim = self.clone();
        cx.defer(move |cx| shim.end_without_windows(cx));
    }

    fn end_without_windows(self: &Rc<Self>, cx: &mut App) {
        let (ends, terminating) = {
            let mut state = self.state.borrow_mut();
            let ends = !state.ended && state.opening == 0 && cx.windows().is_empty();
            state.ended |= ends;
            (ends, state.terminating)
        };
        if ends {
            self.wake_signal.end();
            if terminating {
                // The platform waits in its own loop, and it ends the process after the reply.
                self.reply_to_terminate(true, cx);
            } else {
                (self.on_app_end)(cx);
            }
        }
    }

    /// The texts of the last frame. So a test sees that the window was drawn again.
    #[cfg(any(test, feature = "drawn-texts"))]
    pub fn drawn_texts(&self) -> Vec<String> {
        self.state.borrow().drawn_texts.clone()
    }

    /// The number of calls of `on_wake`.
    #[cfg(any(test, feature = "test-support"))]
    pub fn wake_count(&self) -> u32 {
        self.state.borrow().wake_count
    }

    /// The tree as a batch of commands ([`RetainedTree::to_commands`]).
    #[cfg(any(test, feature = "test-support"))]
    pub fn tree_as_batch(&self) -> Vec<u8> {
        crate::protocol::encode_commands(&self.state.borrow().tree.to_commands())
    }
}

/// A handle is not valid any more when the window closed before. Then there is nothing to do.
fn close(handles: Vec<AnyWindowHandle>, cx: &mut App) {
    for handle in handles {
        let _ = handle.update(cx, |_view, window, _cx| window.remove_window());
    }
}

fn set_title(handles: Vec<AnyWindowHandle>, title: &str, cx: &mut App) {
    for handle in handles {
        let _ = handle.update(cx, |_view, window, _cx| window.set_window_title(title));
    }
}

/// The root view of a window. It builds the elements from the retained tree for each frame, with no
/// call to Scala.
struct RootView {
    shim: Rc<Shim>,
    window: WindowId,
    /// The last frame had nodes that are too deep. So each problem gives one message, not one for
    /// each frame.
    too_deep: bool,
}

impl Render for RootView {
    fn render(&mut self, window: &mut Window, _cx: &mut Context<Self>) -> impl IntoElement {
        let mut drawn = Drawn::default();
        // A dialog of the platform stops the input of the window. GPUI's own question does not.
        let layer = window
            .has_active_prompt()
            .then(|| InputLayer::new(window.viewport_size()));
        let root = {
            let state = self.shim.state.borrow();
            state.tree.window(self.window).and_then(|window| {
                build_root(&state.tree, window.root, layer, &self.shim, &mut drawn)
            })
        };
        if drawn.too_deep && !self.too_deep {
            crate::warn(&format!(
                "The window {} has elements with more than {MAX_DRAWN_LEVELS} levels. \
                 The deeper elements do not show.",
                self.window.0 as i64
            ));
        }
        self.too_deep = drawn.too_deep;
        #[cfg(any(test, feature = "drawn-texts"))]
        {
            self.shim.state.borrow_mut().drawn_texts = drawn.texts;
        }
        root.unwrap_or_else(|| div().into_any_element())
    }
}

impl EventSink for Rc<Shim> {
    fn emit(&self, event: Event, window: &Window, cx: &mut App) {
        match event {
            Event::MouseMove { .. } | Event::Scroll { .. } => {
                self.send_with_next_frame(event, window);
            }
            Event::Click { .. }
            | Event::MouseDown { .. }
            | Event::MouseUp { .. }
            | Event::Hover { .. }
            | Event::WindowOpened { .. }
            | Event::WindowClosed { .. }
            | Event::StartFailed { .. }
            | Event::CloseDelayed => self.send(event, cx),
        }
    }
}

#[cfg(test)]
#[path = "app_tests.rs"]
mod tests;
