//! The C front end of the gpui4s shim: the `extern "C"` functions that Scala Native calls.
//!
//! This is the spike of step 1 of the design. It has 2 of the 5 functions of section 4.2 of the
//! design, `g4s_set_callbacks` and `g4s_run`, and 1 of the 3 callbacks, `on_event`.
//!
//! Rules of the design (sections 3.3 and 4.2) that this file follows:
//!
//! - Scala calls these functions only on the User Interface (UI) thread, and the shim calls Scala
//!   only on that thread.
//! - The UI thread owns the state of the shim. The callback is in a thread-local cell, with no
//!   lock. So a thread that did not call `g4s_set_callbacks` has no callback.
//! - No pointer outlives a call. The shim keeps only the function pointer of the callback.
//! - The shim holds no borrow of its state while it calls Scala. It copies the function pointer
//!   out of the cell first.
//! - A Rust panic never crosses the boundary. Each function catches it and returns a status.

#[cfg(not(target_os = "macos"))]
compile_error!("gpui4s-shim-c supports only macOS in step 1 of the design");

use std::cell::Cell;
use std::panic::{self, AssertUnwindSafe};
use std::rc::Rc;

use gpui4s_shim_core::{self as shim_core, OnAppEnd, OnClick};

/// The function completed.
pub const G4S_OK: i32 = Status::Ok as i32;
/// The shim caught a Rust panic. The message of the panic is on the standard error stream.
pub const G4S_ERR_PANIC: i32 = Status::Panic as i32;
/// The calling thread did not call `g4s_set_callbacks` before this function.
pub const G4S_ERR_CALLBACKS_NOT_SET: i32 = Status::CallbacksNotSet as i32;
/// An argument is not valid, for example a null callback.
pub const G4S_ERR_INVALID_ARGUMENT: i32 = Status::InvalidArgument as i32;
/// GPUI could not open the window.
pub const G4S_ERR_WINDOW_NOT_OPENED: i32 = Status::WindowNotOpened as i32;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
enum Status {
    Ok = 0,
    Panic = 1,
    CallbacksNotSet = 2,
    InvalidArgument = 3,
    WindowNotOpened = 4,
}

/// The callback for a batch of events. The shim calls it on the UI thread.
///
/// `batch` points to `len` bytes that are valid only during the call. The spike has no protocol
/// yet, so the batch is always empty, and one call means one click on the fixed element.
pub type OnEvent = unsafe extern "C" fn(batch: *const u8, len: usize);

thread_local! {
    static ON_EVENT: Cell<Option<OnEvent>> = const { Cell::new(None) };
}

/// The batch of the spike: no bytes.
static EMPTY_BATCH: [u8; 0] = [];

/// Runs `body`, and turns its result or its panic into a status.
fn guard(body: impl FnOnce() -> Result<(), Status>) -> i32 {
    match panic::catch_unwind(AssertUnwindSafe(body)) {
        Ok(Ok(())) => Status::Ok as i32,
        Ok(Err(status)) => status as i32,
        Err(payload) => {
            shim_core::log("caught a Rust panic at the boundary");
            // The payload of a panic can panic again when it is dropped, so do not drop it.
            std::mem::forget(payload);
            Status::Panic as i32
        }
    }
}

fn on_event_of_this_thread() -> Result<OnEvent, Status> {
    ON_EVENT.get().ok_or(Status::CallbacksNotSet)
}

/// Makes the function that tells Scala about a click on the fixed element.
fn click_sender(on_event: OnEvent) -> OnClick {
    Rc::new(move || {
        shim_core::log("click on the fixed element: calling on_event");
        // SAFETY: Scala gave this function pointer to `g4s_set_callbacks` on this thread. It is a
        // static function, so it is valid for the whole life of the process. The pointer and the
        // length describe a valid, empty batch.
        unsafe { on_event(EMPTY_BATCH.as_ptr(), EMPTY_BATCH.len()) };
        shim_core::log("on_event returned");
    })
}

/// Ends the event loop of the app, so that `Application::run` returns.
///
/// The spike does not call GPUI's `App::quit` here. On macOS, `App::quit` calls
/// `-[NSApplication terminate:]`, and AppKit then ends the process with `exit`. So
/// `Application::run` would never return. `-[NSApplication stop:]` ends only the loop.
fn end_event_loop() -> OnAppEnd {
    Rc::new(|_cx: &mut gpui::App| {
        use objc2::MainThreadMarker;
        use objc2_app_kit::{NSApplication, NSEvent, NSEventModifierFlags, NSEventType};
        use objc2_foundation::NSPoint;

        let Some(main_thread) = MainThreadMarker::new() else {
            shim_core::log("cannot stop the event loop: this is not the main thread");
            return;
        };
        let app = NSApplication::sharedApplication(main_thread);
        app.stop(None);
        // `stop:` has an effect only after the loop handles an event, so give it one.
        let event = NSEvent::otherEventWithType_location_modifierFlags_timestamp_windowNumber_context_subtype_data1_data2(
            NSEventType::ApplicationDefined,
            NSPoint::new(0.0, 0.0),
            NSEventModifierFlags::empty(),
            0.0,
            0,
            None,
            0,
            0,
            0,
        );
        if let Some(event) = event {
            app.postEvent_atStart(&event, true);
        }
        shim_core::log("asked AppKit to stop the event loop");
    })
}

/// Stores the callback of the calling thread. Call it on the UI thread before `g4s_run`.
///
/// Returns `G4S_ERR_INVALID_ARGUMENT` for a null callback.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_set_callbacks(on_event: Option<OnEvent>) -> i32 {
    guard(|| {
        let on_event = on_event.ok_or(Status::InvalidArgument)?;
        ON_EVENT.set(Some(on_event));
        Ok(())
    })
}

/// Starts GPUI with one window, and blocks until the last window closes.
///
/// Call it on the main thread of the process. On another thread, GPUI panics on macOS, and this
/// function returns `G4S_ERR_PANIC`. The spike does not read `config`.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_run(_config: *const u8, _len: usize) -> i32 {
    guard(|| {
        let on_event = on_event_of_this_thread()?;
        shim_core::log("g4s_run: start");
        let application = gpui_platform::application();
        let result = shim_core::run(application, click_sender(on_event), end_event_loop());
        shim_core::log("g4s_run: Application::run returned");
        result.map_err(|_| Status::WindowNotOpened)
    })
}

/// Opens the fixed element in a GPUI test window, waits for `pause_millis` milliseconds, and
/// simulates one click at the point (`x`, `y`) of the window content. It needs no display.
///
/// The thread that calls it runs the whole test, and it does not have to be the main thread.
#[cfg(any(test, feature = "test-support"))]
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_click(x: f32, y: f32, pause_millis: u32) -> i32 {
    guard(|| {
        let on_event = on_event_of_this_thread()?;
        if !(x.is_finite() && y.is_finite()) {
            return Err(Status::InvalidArgument);
        }
        let pause = std::time::Duration::from_millis(u64::from(pause_millis));
        shim_core::test_support::click_in_test_window(x, y, pause, click_sender(on_event));
        Ok(())
    })
}

/// Panics inside the shim, so that a test can see that the panic does not cross the boundary.
/// It returns `G4S_ERR_PANIC`.
#[cfg(any(test, feature = "test-support"))]
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_panic() -> i32 {
    guard(|| panic!("g4s_test_panic: this panic is the test of the error rule"))
}

#[cfg(test)]
mod tests {
    use super::*;

    thread_local! {
        static EVENTS: Cell<usize> = const { Cell::new(0) };
        static LAST_BATCH: Cell<Option<(bool, usize)>> = const { Cell::new(None) };
    }

    unsafe extern "C" fn count_event(batch: *const u8, len: usize) {
        EVENTS.set(EVENTS.get() + 1);
        LAST_BATCH.set(Some((batch.is_null(), len)));
    }

    const INSIDE: (f32, f32) = (
        shim_core::FIXED_ELEMENT_LEFT + shim_core::FIXED_ELEMENT_WIDTH / 2.0,
        shim_core::FIXED_ELEMENT_TOP + shim_core::FIXED_ELEMENT_HEIGHT / 2.0,
    );
    const OUTSIDE: (f32, f32) = (400.0, 250.0);

    #[test]
    fn the_status_codes_have_the_documented_values() {
        assert_eq!(
            [
                G4S_OK,
                G4S_ERR_PANIC,
                G4S_ERR_CALLBACKS_NOT_SET,
                G4S_ERR_INVALID_ARGUMENT,
                G4S_ERR_WINDOW_NOT_OPENED
            ],
            [0, 1, 2, 3, 4]
        );
    }

    #[test]
    fn guard_returns_ok_when_the_body_succeeds() {
        assert_eq!(guard(|| Ok(())), G4S_OK);
    }

    #[test]
    fn guard_returns_the_status_of_a_body_that_fails() {
        assert_eq!(
            guard(|| Err(Status::InvalidArgument)),
            G4S_ERR_INVALID_ARGUMENT
        );
        assert_eq!(
            guard(|| Err(Status::WindowNotOpened)),
            G4S_ERR_WINDOW_NOT_OPENED
        );
    }

    #[test]
    fn guard_catches_a_panic_and_returns_the_panic_status() {
        assert_eq!(guard(|| panic!("a panic inside the body")), G4S_ERR_PANIC);
    }

    #[test]
    fn g4s_test_panic_returns_the_panic_status() {
        assert_eq!(g4s_test_panic(), G4S_ERR_PANIC);
    }

    #[test]
    fn g4s_set_callbacks_rejects_a_null_callback() {
        assert_eq!(g4s_set_callbacks(None), G4S_ERR_INVALID_ARGUMENT);
        assert_eq!(
            g4s_test_click(INSIDE.0, INSIDE.1, 0),
            G4S_ERR_CALLBACKS_NOT_SET
        );
    }

    #[test]
    fn g4s_test_click_needs_the_callbacks() {
        assert_eq!(
            g4s_test_click(INSIDE.0, INSIDE.1, 0),
            G4S_ERR_CALLBACKS_NOT_SET
        );
    }

    #[test]
    fn g4s_run_needs_the_callbacks() {
        // It returns before it starts GPUI, so this test opens no window.
        assert_eq!(g4s_run(std::ptr::null(), 0), G4S_ERR_CALLBACKS_NOT_SET);
    }

    #[test]
    fn a_click_on_the_fixed_element_calls_on_event_once_with_an_empty_batch() {
        assert_eq!(g4s_set_callbacks(Some(count_event)), G4S_OK);

        assert_eq!(g4s_test_click(INSIDE.0, INSIDE.1, 0), G4S_OK);

        assert_eq!(EVENTS.get(), 1);
        assert_eq!(LAST_BATCH.get(), Some((false, 0)));
    }

    #[test]
    fn each_call_of_g4s_test_click_on_the_fixed_element_calls_on_event() {
        assert_eq!(g4s_set_callbacks(Some(count_event)), G4S_OK);

        for expected in 1..=3 {
            assert_eq!(g4s_test_click(INSIDE.0, INSIDE.1, 0), G4S_OK);
            assert_eq!(EVENTS.get(), expected);
        }
    }

    #[test]
    fn a_click_outside_the_fixed_element_does_not_call_on_event() {
        assert_eq!(g4s_set_callbacks(Some(count_event)), G4S_OK);

        assert_eq!(g4s_test_click(OUTSIDE.0, OUTSIDE.1, 0), G4S_OK);

        assert_eq!(EVENTS.get(), 0);
    }

    #[test]
    fn g4s_test_click_rejects_a_point_that_is_not_finite() {
        assert_eq!(g4s_set_callbacks(Some(count_event)), G4S_OK);

        for (x, y) in [
            (f32::NAN, INSIDE.1),
            (INSIDE.0, f32::NAN),
            (f32::INFINITY, INSIDE.1),
            (INSIDE.0, f32::NEG_INFINITY),
        ] {
            assert_eq!(g4s_test_click(x, y, 0), G4S_ERR_INVALID_ARGUMENT);
        }
        assert_eq!(EVENTS.get(), 0);
    }

    #[test]
    fn g4s_test_click_waits_for_the_pause() {
        assert_eq!(g4s_set_callbacks(Some(count_event)), G4S_OK);
        let start = std::time::Instant::now();

        assert_eq!(g4s_test_click(INSIDE.0, INSIDE.1, 50), G4S_OK);

        assert!(start.elapsed() >= std::time::Duration::from_millis(50));
        assert_eq!(EVENTS.get(), 1);
    }

    #[test]
    fn the_callbacks_belong_to_the_thread_that_set_them() {
        assert_eq!(g4s_set_callbacks(Some(count_event)), G4S_OK);

        let status_on_another_thread =
            std::thread::spawn(|| g4s_test_click(INSIDE.0, INSIDE.1, 0)).join();

        assert_eq!(
            status_on_another_thread.ok(),
            Some(G4S_ERR_CALLBACKS_NOT_SET)
        );
        assert_eq!(EVENTS.get(), 0);
    }

    #[test]
    fn g4s_run_on_a_thread_that_is_not_the_main_thread_returns_the_panic_status() {
        // GPUI panics with "Mac platform not created on main thread" before it opens a window.
        // The test makes its own thread, so that it never runs on the main thread.
        let status = std::thread::spawn(|| {
            assert_eq!(g4s_set_callbacks(Some(count_event)), G4S_OK);
            g4s_run(std::ptr::null(), 0)
        })
        .join();

        assert_eq!(status.ok(), Some(G4S_ERR_PANIC));
    }
}
