//! The core of the gpui4s shim: the code that the C front end and the web front end share.
//!
//! This is the spike of steps 1 and 2 of the design. It has one window with one fixed element, and
//! it tells the front end about each click on that element. Later steps replace the fixed element
//! with the retained tree of the design.
//!
//! Thread rule: all functions of this crate run on the User Interface (UI) thread, and the crate
//! calls the functions that the front end gives only on that thread.
//!
//! The module [`protocol`] has the messages between Scala and the shim. The spike does not use it.

pub mod protocol;
pub mod tree;

use std::borrow::Cow;
#[cfg(not(target_family = "wasm"))]
use std::cell::RefCell;
use std::fmt;
use std::rc::Rc;

use gpui::{
    App, Application, Bounds, Context, IntoElement, Pixels, Render, TitlebarOptions, Window,
    WindowBounds, WindowOptions, div, point, prelude::*, px, rgb, size,
};

/// The function that the shim calls when the fixed element gets a click.
pub type OnClick = Rc<dyn Fn()>;

/// The function that the shim calls when the app has no window left, or when it cannot open one.
pub type OnAppEnd = Rc<dyn Fn(&mut App)>;

/// The function that the shim calls when it cannot show the window.
pub type OnFailure = Rc<dyn Fn(RunError)>;

/// The width of the window of the spike, in pixels.
pub const WINDOW_WIDTH: f32 = 480.0;
/// The height of the window of the spike, in pixels.
pub const WINDOW_HEIGHT: f32 = 320.0;

/// The distance from the left side of the window to the fixed element, in pixels.
pub const FIXED_ELEMENT_LEFT: f32 = 40.0;
/// The distance from the top of the window content to the fixed element, in pixels.
pub const FIXED_ELEMENT_TOP: f32 = 40.0;
/// The width of the fixed element, in pixels.
pub const FIXED_ELEMENT_WIDTH: f32 = 240.0;
/// The height of the fixed element, in pixels.
pub const FIXED_ELEMENT_HEIGHT: f32 = 120.0;

/// The place of the fixed element in the window content.
pub fn fixed_element_bounds() -> Bounds<Pixels> {
    Bounds::new(
        point(px(FIXED_ELEMENT_LEFT), px(FIXED_ELEMENT_TOP)),
        size(px(FIXED_ELEMENT_WIDTH), px(FIXED_ELEMENT_HEIGHT)),
    )
}

/// Prints one line that tells what the shim does, so that a person can follow a run.
///
/// The line goes to the standard output stream. A browser has none, so on the web the line goes to
/// the browser console.
pub fn log(message: &str) {
    write_log_line(&format!("[shim] {message}"));
}

#[cfg(target_family = "wasm")]
fn write_log_line(line: &str) {
    use wasm_bindgen::prelude::wasm_bindgen;

    #[wasm_bindgen]
    extern "C" {
        #[wasm_bindgen(js_namespace = console, js_name = log)]
        fn console_log(line: &str);
    }

    console_log(line);
}

#[cfg(not(target_family = "wasm"))]
fn write_log_line(line: &str) {
    use std::io::Write;

    // A failed write must not become a panic, because the front end also logs outside its panic
    // guard.
    let _ = writeln!(std::io::stdout().lock(), "{line}");
}

/// The root view of the window: a background and one fixed element.
pub struct FixedElementView {
    on_click: OnClick,
}

impl FixedElementView {
    pub fn new(on_click: OnClick) -> Self {
        Self { on_click }
    }
}

impl Render for FixedElementView {
    fn render(&mut self, _window: &mut Window, _cx: &mut Context<Self>) -> impl IntoElement {
        let on_click = self.on_click.clone();
        div().size_full().bg(rgb(0x1e1e2e)).child(
            div()
                .id("g4s-fixed-element")
                .absolute()
                .left(px(FIXED_ELEMENT_LEFT))
                .top(px(FIXED_ELEMENT_TOP))
                .w(px(FIXED_ELEMENT_WIDTH))
                .h(px(FIXED_ELEMENT_HEIGHT))
                .flex()
                .items_center()
                .justify_center()
                .bg(rgb(0x2563eb))
                .text_color(rgb(0xffffff))
                .child("Click me")
                // GPUI lends `&mut App` to this handler. The shim holds no borrow of its own
                // state here, so the front end can call into Scala.
                .on_click(move |_event, _window, _cx| on_click()),
        )
    }
}

/// Why the shim could not show the window.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RunError {
    /// GPUI could not open the window.
    WindowNotOpened(String),
    /// GPUI could not load a font that the front end gave.
    FontNotLoaded(String),
}

impl fmt::Display for RunError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            RunError::WindowNotOpened(reason) => {
                write!(formatter, "GPUI could not open the window: {reason}")
            }
            RunError::FontNotLoaded(reason) => {
                write!(formatter, "GPUI could not load a font: {reason}")
            }
        }
    }
}

impl std::error::Error for RunError {}

/// What a front end gives to [`start`].
pub struct FrontEnd {
    /// The font files that the shim loads before it opens the window. The desktop uses the fonts
    /// of the system and gives none. On the web, GPUI has no font and panics without one.
    pub fonts: Vec<Cow<'static, [u8]>>,
    pub on_click: OnClick,
    /// It gets the GPUI context when the last window closes, or when the window cannot open. The
    /// front end must end the event loop there, in the way of its platform.
    pub on_app_end: OnAppEnd,
    /// It gets the reason when the window cannot open. The shim calls it before `on_app_end`.
    pub on_failure: OnFailure,
}

/// Starts the GPUI app with one window that shows the fixed element.
///
/// On the desktop, this function blocks until `Application::run` returns. On the web, it returns
/// before the window opens, so an error reaches only `on_failure`.
pub fn start(application: Application, front_end: FrontEnd) {
    application.run(move |cx: &mut App| launch(cx, front_end));
}

/// Starts the GPUI app as [`start`] does, blocks until `Application::run` returns, and gives the
/// failure as its result. It is for the desktop only.
#[cfg(not(target_family = "wasm"))]
pub fn run(
    application: Application,
    on_click: OnClick,
    on_app_end: OnAppEnd,
) -> Result<(), RunError> {
    let failure: Rc<RefCell<Option<RunError>>> = Rc::new(RefCell::new(None));

    start(
        application,
        FrontEnd {
            fonts: Vec::new(),
            on_click,
            on_app_end,
            on_failure: Rc::new({
                let failure = failure.clone();
                move |error| {
                    failure.replace(Some(error));
                }
            }),
        },
    );

    match failure.take() {
        Some(error) => Err(error),
        None => Ok(()),
    }
}

/// Loads the fonts and opens the window. GPUI calls it when the app is ready.
fn launch(cx: &mut App, front_end: FrontEnd) {
    let FrontEnd {
        fonts,
        on_click,
        on_app_end,
        on_failure,
    } = front_end;
    log("app launched");

    let fail = {
        let on_app_end = on_app_end.clone();
        move |error: RunError, cx: &mut App| {
            log(&format!("{error}"));
            on_failure(error);
            on_app_end(cx);
        }
    };

    if !fonts.is_empty()
        && let Err(error) = cx.text_system().add_fonts(fonts)
    {
        fail(RunError::FontNotLoaded(format!("{error:#}")), cx);
        return;
    }

    cx.on_window_closed(move |cx, _window_id| {
        if cx.windows().is_empty() {
            log("last window closed");
            on_app_end(cx);
        }
    })
    .detach();

    let bounds = Bounds::centered(None, size(px(WINDOW_WIDTH), px(WINDOW_HEIGHT)), cx);
    let options = WindowOptions {
        window_bounds: Some(WindowBounds::Windowed(bounds)),
        titlebar: Some(TitlebarOptions {
            title: Some("gpui4s spike".into()),
            ..Default::default()
        }),
        ..Default::default()
    };
    let window = cx.open_window(options, move |_window, cx| {
        cx.new(|_cx| FixedElementView::new(on_click))
    });

    cx.spawn(async move |cx| match window.await {
        Ok(_) => log("window opened"),
        Err(error) => {
            let error = RunError::WindowNotOpened(format!("{error:#}"));
            cx.update(|cx| fail(error, cx));
        }
    })
    .detach();

    cx.activate(true);
}

/// Functions that run the shim in a GPUI test window. They need no display.
#[cfg(any(test, feature = "test-support"))]
pub mod test_support {
    use std::time::Duration;

    use gpui::{Modifiers, TestAppContext, TestDispatcher, point, px};

    use crate::{FixedElementView, OnClick};

    /// Opens the fixed element in a GPUI test window, waits for `pause`, and simulates one click
    /// at the point (`x`, `y`) of the window content. Then it ends the test app.
    ///
    /// The whole test runs on the thread that calls this function, because the test scheduler of
    /// GPUI belongs to the thread that creates it.
    pub fn click_in_test_window(x: f32, y: f32, pause: Duration, on_click: OnClick) {
        let dispatcher = TestDispatcher::new(0);
        let scheduler = dispatcher.scheduler().clone();
        let mut cx = TestAppContext::build(dispatcher.clone(), None);

        {
            let (_view, window_cx) =
                cx.add_window_view(|_window, _cx| FixedElementView::new(on_click));
            std::thread::sleep(pause);
            window_cx.simulate_click(point(px(x), px(y)), Modifiers::none());
        }

        // The same steps that the `gpui::test` macro runs at the end of a test.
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
}

#[cfg(test)]
mod tests {
    use std::cell::Cell;
    use std::rc::Rc;
    use std::time::Duration;

    use gpui::{Modifiers, TestAppContext, point, px};

    use super::*;

    fn counting_on_click() -> (Rc<Cell<usize>>, OnClick) {
        let clicks = Rc::new(Cell::new(0));
        let on_click: OnClick = {
            let clicks = clicks.clone();
            Rc::new(move || clicks.set(clicks.get() + 1))
        };
        (clicks, on_click)
    }

    fn center_of_fixed_element() -> (f32, f32) {
        (
            FIXED_ELEMENT_LEFT + FIXED_ELEMENT_WIDTH / 2.0,
            FIXED_ELEMENT_TOP + FIXED_ELEMENT_HEIGHT / 2.0,
        )
    }

    #[gpui::test]
    fn a_click_on_the_fixed_element_calls_on_click_once(cx: &mut TestAppContext) {
        let (clicks, on_click) = counting_on_click();
        let (_view, cx) = cx.add_window_view(|_window, _cx| FixedElementView::new(on_click));
        let (x, y) = center_of_fixed_element();

        cx.simulate_click(point(px(x), px(y)), Modifiers::none());

        assert_eq!(clicks.get(), 1);
    }

    #[gpui::test]
    fn each_click_on_the_fixed_element_calls_on_click(cx: &mut TestAppContext) {
        let (clicks, on_click) = counting_on_click();
        let (_view, cx) = cx.add_window_view(|_window, _cx| FixedElementView::new(on_click));
        let (x, y) = center_of_fixed_element();

        for expected in 1..=3 {
            cx.simulate_click(point(px(x), px(y)), Modifiers::none());
            assert_eq!(clicks.get(), expected);
        }
    }

    #[gpui::test]
    fn a_click_outside_the_fixed_element_does_not_call_on_click(cx: &mut TestAppContext) {
        let (clicks, on_click) = counting_on_click();
        let (_view, cx) = cx.add_window_view(|_window, _cx| FixedElementView::new(on_click));

        cx.simulate_click(point(px(400.0), px(250.0)), Modifiers::none());

        assert_eq!(clicks.get(), 0);
    }

    #[gpui::test]
    fn the_fixed_element_has_the_bounds_of_the_constants(cx: &mut TestAppContext) {
        let (clicks, on_click) = counting_on_click();
        let (_view, cx) = cx.add_window_view(|_window, _cx| FixedElementView::new(on_click));
        let bounds = fixed_element_bounds();
        let (left, top) = (FIXED_ELEMENT_LEFT, FIXED_ELEMENT_TOP);
        let (right, bottom) = (left + FIXED_ELEMENT_WIDTH, top + FIXED_ELEMENT_HEIGHT);

        assert_eq!(bounds.origin, point(px(left), px(top)));
        assert_eq!(
            bounds.size,
            size(px(FIXED_ELEMENT_WIDTH), px(FIXED_ELEMENT_HEIGHT))
        );

        // 1 pixel outside each corner: no click.
        for (x, y) in [
            (left - 1.0, top - 1.0),
            (right + 1.0, top - 1.0),
            (left - 1.0, bottom + 1.0),
            (right + 1.0, bottom + 1.0),
        ] {
            cx.simulate_click(point(px(x), px(y)), Modifiers::none());
        }
        assert_eq!(clicks.get(), 0, "a click outside the bounds must not count");

        // 1 pixel inside each corner: a click.
        for (x, y) in [
            (left + 1.0, top + 1.0),
            (right - 1.0, top + 1.0),
            (left + 1.0, bottom - 1.0),
            (right - 1.0, bottom - 1.0),
        ] {
            cx.simulate_click(point(px(x), px(y)), Modifiers::none());
        }
        assert_eq!(clicks.get(), 4, "a click inside the bounds must count");
    }

    #[gpui::test]
    fn a_mouse_down_on_the_element_and_a_mouse_up_outside_is_not_a_click(cx: &mut TestAppContext) {
        let (clicks, on_click) = counting_on_click();
        let (_view, cx) = cx.add_window_view(|_window, _cx| FixedElementView::new(on_click));
        let (x, y) = center_of_fixed_element();

        cx.simulate_mouse_down(
            point(px(x), px(y)),
            gpui::MouseButton::Left,
            Modifiers::none(),
        );
        cx.simulate_mouse_up(
            point(px(400.0), px(250.0)),
            gpui::MouseButton::Left,
            Modifiers::none(),
        );

        assert_eq!(clicks.get(), 0);
    }

    // The tests below do not use `gpui::test`, because `click_in_test_window` makes its own test
    // app. A normal test thread is not the main thread of the process, so they also show that the
    // test app of GPUI does not need the main thread.

    #[test]
    fn click_in_test_window_calls_on_click_for_a_point_on_the_fixed_element() {
        let (clicks, on_click) = counting_on_click();
        let (x, y) = center_of_fixed_element();

        test_support::click_in_test_window(x, y, Duration::ZERO, on_click);

        assert_eq!(clicks.get(), 1);
    }

    #[test]
    fn click_in_test_window_does_not_call_on_click_for_a_point_outside_the_fixed_element() {
        let (clicks, on_click) = counting_on_click();

        test_support::click_in_test_window(400.0, 250.0, Duration::ZERO, on_click);

        assert_eq!(clicks.get(), 0);
    }

    #[test]
    fn click_in_test_window_waits_for_the_pause_before_the_click() {
        let (clicks, on_click) = counting_on_click();
        let (x, y) = center_of_fixed_element();
        let pause = Duration::from_millis(50);

        let start = std::time::Instant::now();
        test_support::click_in_test_window(x, y, pause, on_click);

        assert!(start.elapsed() >= pause);
        assert_eq!(clicks.get(), 1);
    }

    /// Counts the calls that `launch` makes to the front end.
    #[derive(Default)]
    struct Calls {
        clicks: Cell<usize>,
        app_ends: Cell<usize>,
        failures: RefCell<Vec<RunError>>,
    }

    fn recording_front_end() -> (Rc<Calls>, FrontEnd) {
        let calls = Rc::new(Calls::default());
        let front_end = FrontEnd {
            fonts: Vec::new(),
            on_click: Rc::new({
                let calls = calls.clone();
                move || calls.clicks.set(calls.clicks.get() + 1)
            }),
            on_app_end: Rc::new({
                let calls = calls.clone();
                move |_cx| calls.app_ends.set(calls.app_ends.get() + 1)
            }),
            on_failure: Rc::new({
                let calls = calls.clone();
                move |error| calls.failures.borrow_mut().push(error)
            }),
        };
        (calls, front_end)
    }

    #[gpui::test]
    fn launch_opens_one_window_that_shows_the_fixed_element(cx: &mut TestAppContext) {
        let (calls, front_end) = recording_front_end();
        let (x, y) = center_of_fixed_element();

        cx.update(|cx| launch(cx, front_end));
        cx.run_until_parked();

        let windows = cx.windows();
        assert_eq!(windows.len(), 1);
        let mut window_cx = gpui::VisualTestContext::from_window(windows[0], cx);
        window_cx.simulate_click(point(px(x), px(y)), Modifiers::none());
        assert_eq!(calls.clicks.get(), 1);
        assert_eq!(calls.app_ends.get(), 0);
        assert_eq!(*calls.failures.borrow(), Vec::new());
    }

    #[gpui::test]
    fn launch_tells_the_front_end_once_that_the_last_window_closed(cx: &mut TestAppContext) {
        let (calls, front_end) = recording_front_end();
        cx.update(|cx| launch(cx, front_end));
        cx.run_until_parked();

        for window in cx.windows() {
            window
                .update(cx, |_view, window, _cx| window.remove_window())
                .expect("the window must be open");
        }
        cx.run_until_parked();

        assert_eq!(calls.app_ends.get(), 1);
        assert_eq!(*calls.failures.borrow(), Vec::new());
    }

    #[test]
    fn run_error_says_why_the_font_did_not_load() {
        let error = RunError::FontNotLoaded("not a font".to_string());

        assert_eq!(error.to_string(), "GPUI could not load a font: not a font");
    }

    #[test]
    fn run_error_says_why_the_window_did_not_open() {
        let error = RunError::WindowNotOpened("no display".to_string());

        assert_eq!(
            error.to_string(),
            "GPUI could not open the window: no display"
        );
    }
}
