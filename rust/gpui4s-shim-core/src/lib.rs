//! The core of the gpui4s shim: the code that the C front end and the web front end share.
//!
//! - [`protocol`]: the messages between Scala and the shim.
//! - [`tree`]: the nodes and the windows that Scala described.
//! - [`element`]: the GPUI elements for the nodes.
//! - [`app`]: a running app, with its windows and its events.
//! - [`question`]: the question before a close, for a platform with no dialog.
//! - [`wake`]: how another thread asks the UI thread to call Scala.
//!
//! Thread rule: all functions of this crate run on the User Interface (UI) thread, except for
//! `WakeSignal::wake`. The crate calls the functions that the front end gives only on that thread.

pub mod app;
pub mod element;
mod handles;
mod images;
pub mod protocol;
pub mod question;
pub mod tree;
pub mod wake;

use std::rc::Rc;

use gpui::App;

/// The function that the shim calls when the app has no window left, or when it cannot open one.
pub type OnAppEnd = Rc<dyn Fn(&mut App)>;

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
