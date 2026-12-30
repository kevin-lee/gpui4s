//! The C front end of the gpui4s shim: the `extern "C"` functions that Scala Native calls.
//!
//! Rules of the design (sections 3.3 and 4.2) that this file follows:
//!
//! - Scala calls these functions only on the User Interface (UI) thread, and the shim calls Scala
//!   only on that thread. `g4s_wake` is the exception: each thread can call it.
//! - The UI thread owns the state of the shim. It is in thread-local cells, with no lock. So a
//!   thread that did not call `g4s_set_callbacks` has no callback and no app. Only the wake signals
//!   are in a global list with a lock.
//! - No pointer outlives a call. The shim copies what it needs, and keeps only the function pointers
//!   of the callbacks.
//! - The shim holds no borrow of its state while it calls Scala, so Scala can call `g4s_apply` from
//!   inside `on_event`.
//! - A Rust panic never crosses the boundary. Each function catches it and returns a status.

#[cfg(not(target_os = "macos"))]
compile_error!("gpui4s-shim-c supports only macOS in step 4b of the design");

use std::cell::{Cell, RefCell};
use std::panic::{self, AssertUnwindSafe};
use std::rc::Rc;
use std::sync::{Arc, Mutex, PoisonError};

use gpui4s_shim_core::app::{OnTerminateReply, Shim};
use gpui4s_shim_core::protocol::PROTOCOL_VERSION;
use gpui4s_shim_core::wake::WakeSignal;
use gpui4s_shim_core::{self as shim_core, OnAppEnd};

mod http;
mod terminate;
#[cfg(any(test, feature = "test-support"))]
mod test_functions;
#[cfg(any(test, feature = "test-support"))]
pub use test_functions::*;

/// The function completed.
pub const G4S_OK: i32 = Status::Ok as i32;
/// The shim caught a Rust panic. The message of the panic is on the standard error stream.
pub const G4S_ERR_PANIC: i32 = Status::Panic as i32;
/// The calling thread did not call `g4s_set_callbacks` before this function.
pub const G4S_ERR_CALLBACKS_NOT_SET: i32 = Status::CallbacksNotSet as i32;
/// An argument is not valid, for example a null callback.
pub const G4S_ERR_INVALID_ARGUMENT: i32 = Status::InvalidArgument as i32;
/// GPUI could not open a window. The event `StartFailed` has the reason.
pub const G4S_ERR_WINDOW_NOT_OPENED: i32 = Status::WindowNotOpened as i32;
/// `g4s_run` was called before. A process runs one app.
pub const G4S_ERR_ALREADY_STARTED: i32 = Status::AlreadyStarted as i32;
/// The batch of commands is not valid, and it changed nothing. `g4s_last_error` has the reason.
pub const G4S_ERR_BATCH_REJECTED: i32 = Status::BatchRejected as i32;
/// `g4s_apply` was called on a thread where no app runs.
pub const G4S_ERR_NOT_RUNNING: i32 = Status::NotRunning as i32;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
enum Status {
    Ok = 0,
    Panic = 1,
    CallbacksNotSet = 2,
    InvalidArgument = 3,
    WindowNotOpened = 4,
    AlreadyStarted = 5,
    BatchRejected = 6,
    NotRunning = 7,
}

/// The callback for a batch of events. The shim calls it on the UI thread.
///
/// `batch` points to `len` bytes that are valid only during the call. The callback must not throw
/// an exception into the shim, because the process then ends.
pub type OnEvent = unsafe extern "C" fn(batch: *const u8, len: usize);

/// The callback for finished work. The shim calls it on the UI thread after a call of `g4s_wake`.
///
/// Scala then reads its queue of finished effects. The callback must not throw an exception into the
/// shim, because the process then ends.
pub type OnWake = unsafe extern "C" fn();

/// The callback for a request that needs its answer in the frame that GPUI draws now. The shim calls it
/// on the UI thread, with a batch of events as for [`OnEvent`].
///
/// Scala answers with `g4s_apply` before it returns. The callback must not throw an exception into the
/// shim, because the process then ends.
pub type OnRequest = unsafe extern "C" fn(request: *const u8, len: usize);

#[derive(Clone, Copy)]
struct Callbacks {
    on_event: OnEvent,
    on_wake: OnWake,
    on_request: OnRequest,
}

/// The wake signal of each running app. An app process has one app. Several apps run only in tests,
/// where each thread can have one, and `g4s_wake` then wakes all of them. A wake with no finished
/// work does nothing in Scala.
///
/// No code calls Scala while it holds this lock.
static WAKE_SIGNALS: Mutex<Vec<Arc<WakeSignal>>> = Mutex::new(Vec::new());

fn with_wake_signals<A>(body: impl FnOnce(&mut Vec<Arc<WakeSignal>>) -> A) -> A {
    body(&mut WAKE_SIGNALS.lock().unwrap_or_else(PoisonError::into_inner))
}

thread_local! {
    static CALLBACKS: Cell<Option<Callbacks>> = const { Cell::new(None) };
    static SHIM: RefCell<Option<Rc<Shim>>> = const { RefCell::new(None) };
    static STARTED: Cell<bool> = const { Cell::new(false) };
    static LAST_ERROR: RefCell<String> = const { RefCell::new(String::new()) };
}

/// Keeps the app of the calling thread until the end of `g4s_run`, also when GPUI panics.
struct Running;

impl Running {
    fn start(shim: &Rc<Shim>) -> Self {
        set_running(shim);
        Self
    }
}

fn set_running(shim: &Rc<Shim>) {
    with_wake_signals(|signals| signals.push(shim.wake_signal().clone()));
    SHIM.set(Some(shim.clone()));
}

/// After this function, no thread can wake the app of this thread.
fn clear_running() {
    if let Some(shim) = SHIM.take() {
        with_wake_signals(|signals| {
            signals.retain(|signal| !Arc::ptr_eq(signal, shim.wake_signal()))
        });
        shim.wake_signal().end();
    }
}

impl Drop for Running {
    fn drop(&mut self) {
        clear_running();
    }
}

/// Runs `body`, and turns its result or its panic into a status.
fn guard(body: impl FnOnce() -> Result<(), Status>) -> i32 {
    match panic::catch_unwind(AssertUnwindSafe(body)) {
        Ok(Ok(())) => Status::Ok as i32,
        Ok(Err(status)) => status as i32,
        Err(payload) => {
            shim_core::warn("The shim caught a Rust panic");
            // The payload of a panic can panic again when it is dropped, so do not drop it.
            std::mem::forget(payload);
            Status::Panic as i32
        }
    }
}

/// Gives the bytes of a buffer of the caller. A null pointer is valid only for an empty buffer.
///
/// # Safety
///
/// When `bytes` is not null, it must point to `len` bytes that nobody changes during `'a`.
unsafe fn bytes_of<'a>(bytes: *const u8, len: usize) -> Result<&'a [u8], Status> {
    if len == 0 {
        Ok(&[])
    } else if bytes.is_null() || len > isize::MAX as usize {
        Err(Status::InvalidArgument)
    } else {
        // SAFETY: the pointer is not null, and the caller promises the rest.
        Ok(unsafe { std::slice::from_raw_parts(bytes, len) })
    }
}

/// Copies as much of `bytes` as the buffer of the caller can take, and gives the full length.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
unsafe fn copy_out(bytes: &[u8], buffer: *mut u8, capacity: usize) -> usize {
    if !buffer.is_null() {
        // SAFETY: the buffer has `capacity` bytes, and it is not a part of the state of the shim.
        unsafe {
            std::ptr::copy_nonoverlapping(bytes.as_ptr(), buffer, bytes.len().min(capacity));
        }
    }
    bytes.len()
}

fn apply_to(shim: &Shim, batch: &[u8]) -> Result<(), Status> {
    shim.apply(batch).map_err(|error| {
        LAST_ERROR.set(error.to_string());
        Status::BatchRejected
    })
}

/// Makes the app of the calling thread from the first batch of commands.
fn new_shim(
    config: &[u8],
    on_app_end: OnAppEnd,
    on_terminate_reply: OnTerminateReply,
) -> Result<Rc<Shim>, Status> {
    let Callbacks {
        on_event,
        on_wake,
        on_request,
    } = CALLBACKS.get().ok_or(Status::CallbacksNotSet)?;
    let shim = Shim::new(
        Rc::new(move |batch: &[u8]| {
            // SAFETY: Scala gave this function pointer to `g4s_set_callbacks` on this thread. It is
            // a static function, so it is valid for the whole life of the process. The pointer and
            // the length describe a valid batch.
            unsafe { on_event(batch.as_ptr(), batch.len()) };
        }),
        Rc::new(move || {
            // SAFETY: as for `on_event`. The function has no argument.
            unsafe { on_wake() };
        }),
        Rc::new(move |request: &[u8]| {
            // SAFETY: as for `on_event`.
            unsafe { on_request(request.as_ptr(), request.len()) };
        }),
        on_app_end,
        on_terminate_reply,
    );
    apply_to(&shim, config)?;
    Ok(shim)
}

/// Ends the event loop of the app, so that `Application::run` returns.
///
/// The shim does not call GPUI's `App::quit` here. On macOS, `App::quit` calls
/// `-[NSApplication terminate:]`, and AppKit then ends the process with `exit`. So
/// `Application::run` would never return. `-[NSApplication stop:]` ends only the loop.
fn end_event_loop() -> OnAppEnd {
    Rc::new(|_cx: &mut gpui::App| {
        use objc2::MainThreadMarker;
        use objc2_app_kit::{NSApplication, NSEvent, NSEventModifierFlags, NSEventType};
        use objc2_foundation::NSPoint;

        let Some(main_thread) = MainThreadMarker::new() else {
            shim_core::warn("Cannot stop the event loop: this is not the main thread");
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
    })
}

/// The version of the protocol. Each thread can call it.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_protocol_version() -> u32 {
    PROTOCOL_VERSION
}

/// Stores the callbacks of the calling thread. Call it on the UI thread before `g4s_run`.
///
/// Returns `G4S_ERR_INVALID_ARGUMENT` when a callback is null.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_set_callbacks(
    on_event: Option<OnEvent>,
    on_wake: Option<OnWake>,
    on_request: Option<OnRequest>,
) -> i32 {
    guard(|| {
        let on_event = on_event.ok_or(Status::InvalidArgument)?;
        let on_wake = on_wake.ok_or(Status::InvalidArgument)?;
        let on_request = on_request.ok_or(Status::InvalidArgument)?;
        CALLBACKS.set(Some(Callbacks {
            on_event,
            on_wake,
            on_request,
        }));
        Ok(())
    })
}

/// Asks the UI thread to call `on_wake` soon. Each thread can call it, and it does not wait for the
/// UI thread. Several calls can give one call of `on_wake`, which comes after the last of them.
///
/// It does nothing before the start and after the end of the app.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_wake() {
    // A panic has no status here. `guard` prints it.
    let _ = guard(|| {
        with_wake_signals(|signals| signals.iter().for_each(|signal| signal.wake()));
        Ok(())
    });
}

/// Starts GPUI with the first batch of commands, and blocks until the app ends.
///
/// It returns after the last window closed and after the command `Quit`. For a quit from the Dock,
/// from a menu or by a logout, macOS ends the process inside this function. The shim sends
/// `WindowClosed` before that. While a close question is set, a person gets it first.
///
/// Call it on the main thread of the process. On another thread, GPUI panics on macOS, and this
/// function returns `G4S_ERR_PANIC`.
///
/// # Safety
///
/// `config` must point to `len` bytes that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_run(config: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let config = unsafe { bytes_of(config, len) }?;
        if STARTED.get() {
            return Err(Status::AlreadyStarted);
        }
        let shim = new_shim(config, end_event_loop(), terminate::reply())?;
        STARTED.set(true);
        let _running = Running::start(&shim);
        terminate::install();
        gpui_platform::application()
            .with_http_client(Arc::new(http::DesktopHttpClient::new()))
            .run({
                let shim = shim.clone();
                move |cx| shim.launch(cx)
            });
        match shim.failure() {
            Some(_) => Err(Status::WindowNotOpened),
            None => Ok(()),
        }
    })
}

/// Applies a batch of commands to the app of the calling thread. A batch with an error changes
/// nothing. The windows change when the current event callback returns.
///
/// # Safety
///
/// `batch` must point to `len` bytes that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_apply(batch: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let batch = unsafe { bytes_of(batch, len) }?;
        let shim = SHIM.with_borrow(Clone::clone).ok_or(Status::NotRunning)?;
        apply_to(&shim, batch)
    })
}

/// Copies the reason of the last `G4S_ERR_BATCH_REJECTED` of the calling thread into `buffer`, as
/// UTF-8 with no zero byte at the end.
///
/// Returns the length of the whole text in bytes. It can be larger than `capacity`, and then the
/// buffer has only the start of the text. A null `buffer` gives only the length.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_last_error(buffer: *mut u8, capacity: usize) -> usize {
    // SAFETY: the caller promises it.
    LAST_ERROR.with_borrow(|error| unsafe { copy_out(error.as_bytes(), buffer, capacity) })
}

#[cfg(test)]
mod tests;
