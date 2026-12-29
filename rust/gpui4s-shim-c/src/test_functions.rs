//! The functions for the headless tests of Scala Native. They exist only with the feature
//! `test-support`. They run the app in the test platform of GPUI, which needs no display.
//!
//! `g4s_test_start` takes the place of `g4s_run`. It returns when the window is open, so that the
//! test can then act as a person and look at the result. One thread must run a whole test. It does
//! not have to be the main thread.

use std::cell::{Cell, RefCell};
use std::time::Duration;

use gpui::Modifiers;
use gpui4s_shim_core::protocol::NodeId;
use gpui4s_shim_core::test_support::TestApp;

use super::*;

thread_local! {
    static TEST_APP: RefCell<Option<TestApp>> = const { RefCell::new(None) };
    static ENDED: Cell<bool> = const { Cell::new(false) };
}

/// Takes the app out of its cell, because Scala can call the shim during `body`.
fn with_app<A>(body: impl FnOnce(&mut TestApp) -> A) -> Result<A, Status> {
    let mut app = TEST_APP.take().ok_or(Status::NotRunning)?;
    let result = body(&mut app);
    TEST_APP.set(Some(app));
    Ok(result)
}

fn found(found: bool) -> Result<(), Status> {
    if found {
        Ok(())
    } else {
        Err(Status::InvalidArgument)
    }
}

/// Starts an app, and returns when its windows are open. It first ends the app of an earlier test.
///
/// # Safety
///
/// `config` must point to `len` bytes that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_start(config: *const u8, len: usize) -> i32 {
    guard(|| {
        end_app();
        // SAFETY: the caller promises it.
        let config = unsafe { bytes_of(config, len) }?;
        ENDED.set(false);
        let shim = new_shim(config, Rc::new(|_cx| ENDED.set(true)))?;
        set_running(&shim);
        TEST_APP.set(Some(TestApp::launch(&shim)));
        Ok(())
    })
}

/// Waits for `pause_millis` milliseconds, and then clicks the center of a node.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no window shows the node.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_click(node: u64, pause_millis: u32) -> i32 {
    guard(|| {
        std::thread::sleep(Duration::from_millis(u64::from(pause_millis)));
        found(with_app(|app| app.click(NodeId(node), Modifiers::none()))?)
    })
}

/// Closes the first window, as a person does.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_close_window() -> i32 {
    guard(|| found(with_app(|app| app.close_window())?))
}

/// Does what GPUI does before the process ends, for example for a quit from the Dock.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_quit() -> i32 {
    guard(|| with_app(|app| app.quit()))
}

/// Returns 1 when the shim asked the front end to end the event loop, and 0 before that.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_has_ended() -> i32 {
    i32::from(ENDED.get())
}

/// Runs the app until the shim called `on_wake` `count` times since the start of the app. It waits for
/// `timeout_millis` milliseconds at most, and then returns `G4S_ERR_INVALID_ARGUMENT`.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_wait_for_wakes(count: u32, timeout_millis: u32) -> i32 {
    guard(|| {
        let timeout = Duration::from_millis(u64::from(timeout_millis));
        found(with_app(|app| {
            app.run_until(|| g4s_test_wake_count() >= count, timeout)
        })?)
    })
}

/// The number of calls of `on_wake` since the start of the app.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_wake_count() -> u32 {
    SHIM.with_borrow(|shim| shim.as_ref().map_or(0, |shim| shim.wake_count()))
}

/// Copies the texts of the last frame, with a line feed between them, and returns the full length.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_drawn_texts(buffer: *mut u8, capacity: usize) -> usize {
    let texts = SHIM.with_borrow(|shim| {
        shim.as_ref()
            .map_or(String::new(), |shim| shim.drawn_texts().join("\n"))
    });
    // SAFETY: the caller promises it.
    unsafe { copy_out(texts.as_bytes(), buffer, capacity) }
}

/// Copies the title of the first window, and returns the full length.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_title(buffer: *mut u8, capacity: usize) -> usize {
    let title = with_app(|app| app.title())
        .ok()
        .flatten()
        .unwrap_or_default();
    // SAFETY: the caller promises it.
    unsafe { copy_out(title.as_bytes(), buffer, capacity) }
}

/// Copies the retained tree as a batch of commands, and returns the full length.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_tree(buffer: *mut u8, capacity: usize) -> usize {
    let tree = SHIM.with_borrow(|shim| {
        shim.as_ref()
            .map_or(Vec::new(), |shim| shim.tree_as_batch())
    });
    // SAFETY: the caller promises it.
    unsafe { copy_out(&tree, buffer, capacity) }
}

fn end_app() {
    if let Some(app) = TEST_APP.take() {
        app.end();
    }
    clear_running();
}

/// Ends the app of the calling thread. It does nothing when no app runs.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_end() -> i32 {
    guard(|| {
        end_app();
        Ok(())
    })
}

/// Panics inside the shim, so that a test can see that the panic does not cross the boundary.
/// It returns `G4S_ERR_PANIC`.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_panic() -> i32 {
    guard(|| panic!("g4s_test_panic: this panic is the test of the error rule"))
}
