//! Runs an app: it keeps the retained tree, shows it in GPUI windows, and sends events to Scala.
//!
//! Rules of the design (sections 3.3 and 4.3) that this file follows:
//!
//! - [`Shim::apply`] changes only the state of the shim. It needs no GPUI context, so Scala can
//!   call it from inside an event callback, where GPUI lends its context to the shim.
//! - After each event, the shim draws the changed windows again and does the window tasks, because
//!   it has the GPUI context there.
//! - The shim holds no borrow of its state while it calls Scala.

use std::cell::RefCell;
use std::rc::Rc;
use std::sync::Arc;

use gpui::{
    AnyWindowHandle, App, Bounds, Context, EntityId, IntoElement, Render, TitlebarOptions, Window,
    WindowBounds, WindowHandle, WindowOptions, div, prelude::*, px, size,
};

use crate::OnAppEnd;
use crate::element::{ClickHandlers, Drawn, MAX_DRAWN_LEVELS, build, click_event};
use crate::protocol::{Event, NodeId, StartFailure, WindowId, encode_events};
use crate::tree::{BatchError, RetainedTree, WindowTask};
use crate::wake::WakeSignal;

/// The function that gets each batch of events. It must not panic.
pub type OnEvent = Rc<dyn Fn(&[u8])>;

/// The function that the shim calls after another thread finished work. It must not panic.
pub type OnWake = Rc<dyn Fn()>;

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
    /// The number of windows that GPUI opens now.
    opening: usize,
    ended: bool,
    failure: Option<StartFailure>,
    #[cfg(any(test, feature = "test-support"))]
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
    wake_signal: Arc<WakeSignal>,
}

impl Shim {
    /// `on_app_end` gets the GPUI context one time, when the app has no window left. The front end
    /// must end the event loop there, in the way of its platform.
    pub fn new(on_event: OnEvent, on_wake: OnWake, on_app_end: OnAppEnd) -> Rc<Self> {
        Rc::new(Self {
            state: RefCell::default(),
            on_event,
            on_wake,
            on_app_end,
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
        (self.on_wake)();
        self.after_callback(cx);
    }

    fn send(self: &Rc<Self>, event: Event, cx: &mut App) {
        (self.on_event)(&encode_events(&[event]));
        self.after_callback(cx);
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
        }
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
            move |_window, cx| {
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
        let failure = StartFailure::WindowNotOpened { id, message };
        self.state.borrow_mut().failure = Some(failure.clone());
        self.send(Event::StartFailed { failure }, cx);
        self.end_later(cx);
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

    fn end_without_windows(&self, cx: &mut App) {
        let ends = {
            let mut state = self.state.borrow_mut();
            let ends = !state.ended && state.opening == 0 && cx.windows().is_empty();
            state.ended |= ends;
            ends
        };
        if ends {
            self.wake_signal.end();
            (self.on_app_end)(cx);
        }
    }

    /// The texts of the last frame. So a test sees that the window was drawn again.
    #[cfg(any(test, feature = "test-support"))]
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
    fn render(&mut self, _window: &mut Window, _cx: &mut Context<Self>) -> impl IntoElement {
        let mut drawn = Drawn::default();
        let root = {
            let state = self.shim.state.borrow();
            state
                .tree
                .window(self.window)
                .and_then(|window| build(&state.tree, window.root, 1, &self.shim, &mut drawn))
        };
        if drawn.too_deep && !self.too_deep {
            crate::warn(&format!(
                "The window {} has elements with more than {MAX_DRAWN_LEVELS} levels. \
                 The deeper elements do not show.",
                self.window.0 as i64
            ));
        }
        self.too_deep = drawn.too_deep;
        #[cfg(any(test, feature = "test-support"))]
        {
            self.shim.state.borrow_mut().drawn_texts = drawn.texts;
        }
        root.unwrap_or_else(|| div().into_any_element())
    }
}

impl ClickHandlers for Rc<Shim> {
    fn handler(&self, id: NodeId) -> impl Fn(&gpui::ClickEvent, &mut Window, &mut App) + 'static {
        let shim = self.clone();
        move |click, _window, cx| shim.send(click_event(id, click), cx)
    }
}

#[cfg(test)]
#[path = "app_tests.rs"]
mod tests;
