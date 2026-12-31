//! The core of the gpui4s shim: the code that the C front end and the web front end share.
//!
//! - [`protocol`]: the messages between Scala and the shim.
//! - [`tree`]: the nodes and the windows that Scala described.
//! - [`element`]: the GPUI elements for the nodes.
//! - `editor`: the text of a text field, with the cursor, the selection and undo.
//! - `dialogs`: the file dialogs of the platform.
//! - `layers`: popups, menus and tooltips inside a window.
//! - `list`: the rows of a virtual list, and which ones Scala must give.
//! - `menus`: the menus in the menu bar of the platform.
//! - `text_field`: the text field in GPUI, with its keys, the mouse and the clipboard.
//! - [`app`]: a running app, with its windows and its events.
//! - [`question`]: the question before a close, for a platform with no dialog.
//! - [`wake`]: how another thread asks the UI thread to call Scala.
//!
//! Thread rule: all functions of this crate run on the User Interface (UI) thread, except for
//! `WakeSignal::wake`. The crate calls the functions that the front end gives only on that thread.

mod actions;
pub mod app;
pub mod dialogs;
mod drag;
mod drawing;
mod editor;
pub mod element;
mod handles;
mod images;
mod layers;
mod list;
mod menus;
mod motion;
mod placement;
pub mod protocol;
pub mod question;
mod text_field;
pub mod tree;
pub mod wake;

use std::rc::Rc;

use gpui::App;

/// The function that the shim calls when the app has no window left, or when it cannot open one.
pub type OnAppEnd = Rc<dyn Fn(&mut App)>;

/// If the platform has a clipboard for the app. A page of a browser has none when it does not use HTTPS,
/// except for a page of the own computer. GPUI does not check that before it writes, and then the
/// browser throws an error into the shim.
#[cfg(target_family = "wasm")]
pub(crate) fn clipboard_is_available() -> bool {
    browser::has_clipboard()
}

#[cfg(not(target_family = "wasm"))]
pub(crate) fn clipboard_is_available() -> bool {
    true
}

/// If the platform types an unfinished Korean syllable with no mark. macOS does so until the text that it
/// reads back is not the one that it sent. Then it marks the text, as a browser always does.
pub(crate) fn types_korean_with_no_mark() -> bool {
    // The test platform shows what macOS does, on each system.
    cfg!(any(target_os = "macos", test, feature = "test-support"))
}

/// Ends the text of the Input Method Editor (IME) that the platform still has, after a text field
/// finished it. On macOS, GPUI does so for a click.
///
/// In a browser, the text belongs to an invisible field of the page. It ends when that field loses the
/// focus. The browser then calls GPUI, so it must happen when GPUI does nothing else.
#[cfg(target_family = "wasm")]
pub(crate) fn end_platform_composition(cx: &mut App) {
    cx.spawn(async move |_cx| browser::focus_again()).detach();
}

#[cfg(not(target_family = "wasm"))]
pub(crate) fn end_platform_composition(_cx: &mut App) {}

#[cfg(target_family = "wasm")]
mod browser {
    use wasm_bindgen::prelude::wasm_bindgen;

    #[wasm_bindgen(inline_js = "
        export const hasClipboard = () => navigator.clipboard !== undefined;
        export const focusAgain = () => {
          const element = document.activeElement;
          if (element instanceof HTMLTextAreaElement) {
            element.blur();
            element.focus({ preventScroll: true });
          }
        };
    ")]
    extern "C" {
        #[wasm_bindgen(js_name = hasClipboard)]
        pub fn has_clipboard() -> bool;
        #[wasm_bindgen(js_name = focusAgain)]
        pub fn focus_again();
    }
}

/// Tells the developer of an app about a problem that no event can carry. The line goes to the
/// standard error stream, or to the browser console.
pub fn warn(message: &str) {
    write_warning(&format!("[gpui4s] {message}"));
}

#[cfg(target_family = "wasm")]
fn write_warning(line: &str) {
    use wasm_bindgen::prelude::wasm_bindgen;

    #[wasm_bindgen]
    extern "C" {
        #[wasm_bindgen(js_namespace = console, js_name = warn)]
        fn console_warn(line: &str);
    }

    console_warn(line);
}

#[cfg(not(target_family = "wasm"))]
fn write_warning(line: &str) {
    use std::io::Write;

    // A failed write must not become a panic, because the front end also warns outside its panic
    // guard.
    let _ = writeln!(std::io::stderr().lock(), "{line}");
}

#[cfg(any(test, feature = "test-support"))]
pub mod test_support;
