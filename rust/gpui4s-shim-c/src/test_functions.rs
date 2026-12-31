//! The functions for the headless tests of Scala Native. They exist only with the feature
//! `test-support`. They run the app in the test platform of GPUI, which needs no display.
//!
//! `g4s_test_start` takes the place of `g4s_run`. It returns when the window is open, so that the
//! test can then act as a person and look at the result. One thread must run a whole test. It does
//! not have to be the main thread.

use std::cell::{Cell, RefCell};
use std::ffi::OsStr;
use std::os::unix::ffi::OsStrExt;
use std::path::PathBuf;
use std::time::Duration;

use gpui::{Modifiers, ScrollDelta, point, px};
use gpui4s_shim_core::app::Terminate;
use gpui4s_shim_core::protocol::{ImageId, NodeId, WindowId};
use gpui4s_shim_core::test_support::TestApp;

use super::*;

thread_local! {
    static TEST_APP: RefCell<Option<TestApp>> = const { RefCell::new(None) };
    static ENDED: Cell<bool> = const { Cell::new(false) };
    /// What the shim answered after `Terminate::Later`.
    static TERMINATE_REPLY: Cell<Option<bool>> = const { Cell::new(None) };
}

/// Takes the app out of its cell, because Scala can call the shim during `body`.
fn with_app<A>(body: impl FnOnce(&mut TestApp) -> A) -> Result<A, Status> {
    let mut app = TEST_APP.take().ok_or(Status::NotRunning)?;
    let result = body(&mut app);
    TEST_APP.set(Some(app));
    Ok(result)
}

/// # Safety
///
/// `text` must point to `len` bytes that nobody changes while the caller uses the result.
unsafe fn text_of<'a>(text: *const u8, len: usize) -> Result<&'a str, Status> {
    // SAFETY: the caller promises it.
    let bytes = unsafe { bytes_of(text, len) }?;
    std::str::from_utf8(bytes).map_err(|_| Status::InvalidArgument)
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
        TERMINATE_REPLY.set(None);
        let shim = new_shim(
            config,
            Rc::new(|_cx| ENDED.set(true)),
            Rc::new(|ends| TERMINATE_REPLY.set(Some(ends))),
        )?;
        set_running(&shim);
        TEST_APP.set(Some(TestApp::launch(&shim)));
        Ok(())
    })
}

/// All later functions are for this window, and it becomes the active one, as after a click into it. Without a call,
/// they are for the first window. The functions for a node also need the window of the node.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_select_window(window: u64) -> i32 {
    guard(|| with_app(|app| app.select(WindowId(window))))
}

/// The number of open windows.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_window_count() -> i32 {
    with_app(|app| app.window_count()).map_or(0, |count| count as i32)
}

/// The window that was active last, or 0.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_active_window() -> u64 {
    SHIM.with_borrow(|shim| {
        (shim.as_ref())
            .and_then(|shim| shim.active_window())
            .map_or(0, |window| window.0)
    })
}

/// The number of frames that a window drew.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_frames(window: u64) -> u32 {
    SHIM.with_borrow(|shim| {
        (shim.as_ref()).map_or(0, |shim| shim.frames_of(WindowId(window)) as u32)
    })
}

/// The window that [`g4s_test_select_window`] selected.
fn selected_window() -> Option<WindowId> {
    with_app(|app| app.selected()).ok().flatten()
}

/// Clicks the center of a node.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no window shows the node.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_click(node: u64) -> i32 {
    guard(|| found(with_app(|app| app.click(NodeId(node), Modifiers::none()))?))
}

/// Moves the mouse to the center of a node.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no window shows the node.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_move_over(node: u64) -> i32 {
    guard(|| found(with_app(|app| app.move_over(NodeId(node)))?))
}

/// Moves the mouse to a place in the first window, in pixels.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_move_to(x: f32, y: f32) -> i32 {
    guard(|| with_app(|app| app.move_to(x, y)))
}

/// Moves the mouse to a place in the first window with the left mouse button down, in pixels.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_drag_to(x: f32, y: f32) -> i32 {
    guard(|| with_app(|app| app.move_with(x, y, Some(gpui::MouseButton::Left))))
}

/// Presses the left mouse button at a place in the first window, in pixels.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_press_at(x: f32, y: f32) -> i32 {
    guard(|| with_app(|app| app.button_down(x, y, gpui::MouseButton::Left)))
}

/// Releases the left mouse button at a place in the first window, in pixels.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_release_at(x: f32, y: f32) -> i32 {
    guard(|| with_app(|app| app.button_up(x, y, gpui::MouseButton::Left)))
}

/// Moves the clock of the app forward, runs the timers that are due, and draws the window again.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_advance(millis: u32) -> i32 {
    guard(|| {
        with_app(|app| {
            app.advance(Duration::from_millis(u64::from(millis)));
            app.update(|cx| cx.refresh_windows());
        })
    })
}

/// Presses the left mouse button at the center of a node, and does not release it.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no window shows the node.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_press(node: u64) -> i32 {
    guard(|| found(with_app(|app| app.press(NodeId(node)))?))
}

/// Releases the left mouse button at the center of a node.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no window shows the node.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_release(node: u64) -> i32 {
    guard(|| found(with_app(|app| app.release(NodeId(node)))?))
}

/// Scrolls by `y` pixels with the mouse over the center of a node. A negative number shows what is
/// below. Returns `G4S_ERR_INVALID_ARGUMENT` when no window shows the node.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_scroll(node: u64, y: f32) -> i32 {
    guard(|| {
        let delta = ScrollDelta::Pixels(point(px(0.0), px(y)));
        found(with_app(|app| app.scroll(NodeId(node), delta))?)
    })
}

/// Presses a key, for example `enter` or `shift-tab`. `is_held` is 1 when the keyboard repeats it.
/// It returns `G4S_ERR_PANIC` for a name that GPUI cannot read.
///
/// # Safety
///
/// `key` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_key_down(key: *const u8, len: usize, is_held: i32) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let key = unsafe { text_of(key, len) }?;
        with_app(|app| app.key_down(key, is_held == 1))
    })
}

/// Releases a key.
///
/// # Safety
///
/// `key` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_key_up(key: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let key = unsafe { text_of(key, len) }?;
        with_app(|app| app.key_up(key))
    })
}

/// Types a text into the field with the focus, one character after the other.
///
/// # Safety
///
/// `text` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_type_text(text: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let text = unsafe { text_of(text, len) }?;
        with_app(|app| app.type_text(text))
    })
}

/// Shows text of the Input Method Editor (IME) that is not finished.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no field has the focus.
///
/// # Safety
///
/// `text` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_compose(text: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let text = unsafe { text_of(text, len) }?;
        found(with_app(|app| app.compose(text))?)
    })
}

/// The IME finishes its text.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no field has the focus.
///
/// # Safety
///
/// `text` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_commit(text: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let text = unsafe { text_of(text, len) }?;
        found(with_app(|app| app.commit(text))?)
    })
}

/// Copies what a text field shows, and returns the full length. It has 4 lines: the start of the
/// selection, the cursor, the text that the IME did not finish, and the whole text. The first 2 are
/// numbers of UTF-16 units. It is empty when no window shows the field.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_field(node: u64, buffer: *mut u8, capacity: usize) -> usize {
    let field = SHIM.with_borrow(|shim| {
        shim.as_ref()
            .and_then(|shim| shim.field_state(NodeId(node)))
            .map_or(String::new(), |field| field.to_lines())
    });
    // SAFETY: the caller promises it.
    unsafe { copy_out(field.as_bytes(), buffer, capacity) }
}

/// Copies the text in the clipboard of the test platform, and returns the full length.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_clipboard(buffer: *mut u8, capacity: usize) -> usize {
    let text = with_app(|app| app.clipboard())
        .ok()
        .flatten()
        .unwrap_or_default();
    // SAFETY: the caller promises it.
    unsafe { copy_out(text.as_bytes(), buffer, capacity) }
}

/// Puts a text into the clipboard of the test platform, as another app does.
///
/// # Safety
///
/// `text` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_set_clipboard(text: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let text = unsafe { text_of(text, len) }?;
        with_app(|app| app.set_clipboard(text))
    })
}

/// The node that had the focus in the last frame. It is 0 when no node had it, because Scala gives
/// no node this ID.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_focus() -> u64 {
    let selected = selected_window();
    SHIM.with_borrow(|shim| {
        shim.as_ref()
            .and_then(|shim| match selected {
                Some(window) => shim.drawn_focus_of(window),
                None => shim.drawn_focus(),
            })
            .map_or(0, |node| node.0)
    })
}

/// Does what GPUI does directly before it draws a frame: the waiting mouse moves and scroll events go
/// to Scala.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_next_frame() -> i32 {
    guard(|| {
        with_app(|app| {
            app.next_frame();
        })
    })
}

/// Writes where the window shows the node: x, y, width and height in pixels.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no window shows the node.
///
/// # Safety
///
/// `out` must point to 4 numbers that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_bounds(node: u64, out: *mut [f32; 4]) -> i32 {
    guard(|| {
        let (x, y, width, height) =
            with_app(|app| app.bounds(NodeId(node)))?.ok_or(Status::InvalidArgument)?;
        // SAFETY: the caller promises it.
        unsafe { out.write([x, y, width, height]) };
        Ok(())
    })
}

/// The paths in `bytes`, one on each line. A path does not have to be valid Unicode.
fn paths_of(bytes: &[u8]) -> Vec<PathBuf> {
    (bytes.split(|&byte| byte == b'\n'))
        .filter(|path| !path.is_empty())
        .map(|path| PathBuf::from(OsStr::from_bytes(path)))
        .collect()
}

/// Drags files from another app to a place in the first window. `paths` has one path on each line.
///
/// # Safety
///
/// `paths` must point to `len` bytes that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_drag_files(paths: *const u8, len: usize, x: f32, y: f32) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let paths = paths_of(unsafe { bytes_of(paths, len) }?);
        with_app(|app| app.drag_files(x, y, &paths))
    })
}

/// Drops the files of `g4s_test_drag_files`.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_drop_files(x: f32, y: f32) -> i32 {
    guard(|| with_app(|app| app.drop_files(x, y)))
}

/// Which file dialog waits for an answer: 0 none, 1 one that opens files or folders, 2 one for a new file.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_dialog() -> i32 {
    with_app(|app| match (app.has_open_dialog(), app.has_save_dialog()) {
        (true, _) => 1,
        (false, true) => 2,
        (false, false) => 0,
    })
    .unwrap_or(0)
}

/// Selects the paths in the file dialog that waits, one on each line. With no path, it cancels the dialog.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no dialog is open.
///
/// # Safety
///
/// `paths` must point to `len` bytes that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_answer_dialog(paths: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let paths = paths_of(unsafe { bytes_of(paths, len) }?);
        found(with_app(|app| {
            if app.has_open_dialog() {
                let paths = Some(paths).filter(|paths| !paths.is_empty());
                app.choose_paths(paths).is_some()
            } else {
                let path = paths.into_iter().next();
                app.choose_new_path(path).is_some()
            }
        })?)
    })
}

/// Copies the items of the menus, one on each line, and returns the full length. A line is for example
/// `File > Save [cmd-s] (gray)`.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_menus(buffer: *mut u8, capacity: usize) -> usize {
    let lines = with_app(|app| app.menu_lines()).unwrap_or_default();
    // SAFETY: the caller promises it.
    unsafe { copy_out(lines.join("\n").as_bytes(), buffer, capacity) }
}

/// Clicks a menu item, for example `File > Save`.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when it is gray, or when there is none.
///
/// # Safety
///
/// `path` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_click_menu(path: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let path = unsafe { text_of(path, len) }?;
        found(with_app(|app| app.click_menu(path))?)
    })
}

/// Presses and releases a key, and gives it to the menus when the window does not use it, as macOS does for a
/// key with Command. Returns 1 when a menu item had the key, and 0 when not.
///
/// # Safety
///
/// `key` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_key_with_menus(key: *const u8, len: usize) -> i32 {
    // SAFETY: the caller promises it.
    (unsafe { text_of(key, len) })
        .and_then(|key| with_app(|app| app.key_with_menus(key)))
        .map_or(0, |item| i32::from(item.is_some()))
}

/// Clicks the close button of the first window, as a person does.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when the window stays open, or when no window is open.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_close_window() -> i32 {
    guard(|| found(with_app(|app| app.close_window())?))
}

/// Copies the message of the open question, and returns the full length. It is 0 when no question is
/// open.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_question(buffer: *mut u8, capacity: usize) -> usize {
    let message = with_app(|app| app.question())
        .ok()
        .flatten()
        .map_or(String::new(), |(message, _detail)| message);
    // SAFETY: the caller promises it.
    unsafe { copy_out(message.as_bytes(), buffer, capacity) }
}

/// Selects the button with this label in the question. After a quit from the Dock, it then does what
/// AppKit does with the answer.
/// Returns `G4S_ERR_INVALID_ARGUMENT` when no question is open.
///
/// # Safety
///
/// `label` must point to `len` bytes of UTF-8 that nobody changes during the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_answer(label: *const u8, len: usize) -> i32 {
    guard(|| {
        // SAFETY: the caller promises it.
        let label = unsafe { text_of(label, len) }?;
        found(with_app(|app| {
            let answered = app.answer(label);
            if TERMINATE_REPLY.take() == Some(true) {
                app.quit();
            }
            answered
        })?)
    })
}

/// Does what AppKit does for a quit from the Dock: it asks the shim, and ends the app when the shim
/// agrees. Returns `G4S_ERR_INVALID_ARGUMENT` when the shim wants to answer later.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_dock_quit() -> i32 {
    guard(|| {
        let shim = SHIM.with_borrow(Clone::clone).ok_or(Status::NotRunning)?;
        found(with_app(|app| {
            let ends = shim.should_terminate() == Terminate::Now;
            if ends {
                app.quit();
            }
            ends
        })?)
    })
}

/// Does what GPUI does before the process ends.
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
    let selected = selected_window();
    let texts = SHIM.with_borrow(|shim| {
        shim.as_ref().map_or(Vec::new(), |shim| match selected {
            Some(window) => shim.drawn_texts_of(window),
            None => shim.drawn_texts(),
        })
    });
    let texts = texts.join("\n");
    // SAFETY: the caller promises it.
    unsafe { copy_out(texts.as_bytes(), buffer, capacity) }
}

/// Copies the IDs of the images that the last frame drew, with a line feed between them, and returns
/// the full length.
///
/// # Safety
///
/// When `buffer` is not null, it must point to `capacity` bytes that the shim can write.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn g4s_test_drawn_images(buffer: *mut u8, capacity: usize) -> usize {
    let images =
        SHIM.with_borrow(|shim| shim.as_ref().map_or(Vec::new(), |shim| shim.drawn_images()));
    let images: Vec<String> = images.iter().map(u64::to_string).collect();
    // SAFETY: the caller promises it.
    unsafe { copy_out(images.join("\n").as_bytes(), buffer, capacity) }
}

/// Returns 1 when GPUI has the decoded pixels of an image, and 0 when it does not have them.
#[unsafe(no_mangle)]
pub extern "C" fn g4s_test_has_image(image: u64) -> i32 {
    with_app(|app| app.has_image(ImageId(image))).map_or(0, i32::from)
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
