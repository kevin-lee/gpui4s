//! Runs an app in GPUI test windows, with no display.

use std::rc::Rc;
use std::sync::Arc;
use std::time::{Duration, Instant};

use gpui::{
    App, Modifiers, MouseButton, Pixels, Point, TestAppContext, TestDispatcher, VisualTestContext,
};

use crate::app::Shim;
use crate::element::debug_selector;
use crate::protocol::NodeId;
use crate::wake::WakeSignal;

/// An app in the test platform of GPUI. Call [`TestApp::end`] at the end of a test.
///
/// One thread must use it, because the test scheduler of GPUI belongs to the thread that creates
/// it. It does not have to be the main thread of the process.
pub struct TestApp {
    cx: TestAppContext,
    dispatcher: TestDispatcher,
    wake_signal: Arc<WakeSignal>,
}

impl TestApp {
    /// Launches the app and waits until its windows are open.
    pub fn launch(shim: &Rc<Shim>) -> Self {
        let dispatcher = TestDispatcher::new(0);
        let cx = TestAppContext::build(dispatcher.clone(), None);
        // Without it, the test scheduler reports a wake from another thread as an error.
        cx.background_executor.allow_parking();
        // `Application::run` calls the launch function in this way. `TestAppContext::update` would
        // also run the deferred functions after it, and the real platform does not.
        shim.launch(&mut cx.app.borrow_mut());
        cx.run_until_parked();
        Self {
            cx,
            dispatcher,
            wake_signal: shim.wake_signal().clone(),
        }
    }

    /// Runs the app until `done` gives `true`, and waits for wakes of other threads in that time.
    /// `false` means that it did not happen before the timeout.
    pub fn run_until(&self, done: impl Fn() -> bool, timeout: Duration) -> bool {
        let deadline = Instant::now() + timeout;
        loop {
            self.cx.run_until_parked();
            let rest = deadline.saturating_duration_since(Instant::now());
            if done() {
                return true;
            } else if rest.is_zero() {
                return false;
            }
            // A wake puts a task into the test scheduler, and that unparks this thread.
            std::thread::park_timeout(rest);
        }
    }

    /// Clicks the center of a node. `false` means that no window shows the node.
    pub fn click(&mut self, node: NodeId, modifiers: Modifiers) -> bool {
        let clicked = self.window().is_some_and(|mut window| {
            let bounds = window.debug_bounds(selector(node));
            if let Some(bounds) = bounds {
                window.simulate_click(bounds.center(), modifiers);
            }
            bounds.is_some()
        });
        self.cx.run_until_parked();
        clicked
    }

    /// Presses the left mouse button at the center of a node, and does not release it. `false` means
    /// that no window shows the node.
    pub fn press(&mut self, node: NodeId) -> bool {
        self.at_center(node, |window, center| {
            window.simulate_mouse_down(center, MouseButton::Left, Modifiers::none());
        })
    }

    /// Releases the left mouse button at the center of a node.
    pub fn release(&mut self, node: NodeId) -> bool {
        self.at_center(node, |window, center| {
            window.simulate_mouse_up(center, MouseButton::Left, Modifiers::none());
        })
    }

    fn at_center(
        &mut self,
        node: NodeId,
        act: impl FnOnce(&mut VisualTestContext, Point<Pixels>),
    ) -> bool {
        let found = self.window().is_some_and(|mut window| {
            let bounds = window.debug_bounds(selector(node));
            if let Some(bounds) = bounds {
                act(&mut window, bounds.center());
            }
            bounds.is_some()
        });
        self.cx.run_until_parked();
        found
    }

    /// Runs a function with the GPUI context, and draws what it changed.
    pub fn update(&self, change: impl FnOnce(&mut App)) {
        self.cx.update(change);
        self.cx.run_until_parked();
    }

    /// Where the window shows the node, as `(x, y, width, height)` in pixels.
    pub fn bounds(&self, node: NodeId) -> Option<(f32, f32, f32, f32)> {
        let bounds = self.window()?.debug_bounds(selector(node))?;
        Some((
            bounds.origin.x.into(),
            bounds.origin.y.into(),
            bounds.size.width.into(),
            bounds.size.height.into(),
        ))
    }

    /// Closes the first window, as a person does. `false` means that no window is open.
    pub fn close_window(&self) -> bool {
        let closed = self.cx.windows().first().is_some_and(|window| {
            window
                .update(&mut self.cx.clone(), |_view, window, _cx| {
                    window.remove_window();
                })
                .is_ok()
        });
        self.cx.run_until_parked();
        closed
    }

    /// Ends the app as GPUI does before the process ends, for example for a quit from the Dock.
    pub fn quit(&self) {
        self.cx.update(|cx| cx.shutdown());
        self.cx.run_until_parked();
    }

    pub fn window_count(&self) -> usize {
        self.cx.windows().len()
    }

    /// The title of the first window.
    pub fn title(&self) -> Option<String> {
        self.window()?.window_title()
    }

    /// The same steps that the `gpui::test` macro runs at the end of a test.
    pub fn end(self) {
        let Self {
            cx,
            dispatcher,
            wake_signal,
        } = self;
        wake_signal.end();
        let scheduler = dispatcher.scheduler().clone();
        cx.run_until_parked();
        cx.update(|cx| {
            cx.background_executor().forbid_parking();
            cx.quit();
        });
        cx.run_until_parked();
        cx.quit();
        drop(cx);
        dispatcher.drain_tasks();
        scheduler.end_test();
    }

    fn window(&self) -> Option<VisualTestContext> {
        let window = *self.cx.windows().first()?;
        Some(VisualTestContext::from_window(window, &self.cx))
    }
}

/// GPUI wants a text that lives as long as the process. A test uses few nodes, so the memory that
/// it never gets back is small.
fn selector(node: NodeId) -> &'static str {
    Box::leak(debug_selector(node).into_boxed_str())
}
