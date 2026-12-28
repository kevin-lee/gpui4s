//! The functions that `wasm-bindgen` exports to JavaScript.

use std::borrow::Cow;
use std::rc::Rc;

use gpui4s_shim_core::{self as shim_core, FrontEnd, OnClick};
use js_sys::{Function, Uint8Array};
use wasm_bindgen::prelude::*;

use crate::boundary::{Boundary, Status};

/// GPUI has no font in a browser. It maps its default font to the family "IBM Plex Sans".
/// The license of the font is in `fonts/OFL.txt`.
static FONT: &[u8] = include_bytes!("../fonts/IBMPlexSans-Regular.ttf");

thread_local! {
    static BOUNDARY: Boundary<Function> = const { Boundary::new() };
}

/// Prepares the panic hook and the logger. The generated JavaScript calls it one time, when it
/// loads the module.
#[wasm_bindgen(start)]
pub fn prepare() {
    gpui_platform::web_init();
    // `web_init` sets a hook that writes the panic to the browser console. Keep it, and mark the
    // shim after it. The program stops at the end of the hook, because it cannot unwind.
    let write_to_console = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        write_to_console(info);
        BOUNDARY.with(Boundary::mark_panicked);
    }));
}

fn guard(body: impl FnOnce(&Boundary<Function>) -> Result<(), Status>) -> i32 {
    // The browser has one thread, so the reference to the state is valid for the whole call. A
    // callback can call the shim again, because `Boundary` keeps no borrow during a call.
    BOUNDARY.with(|boundary| boundary.call(|| body(boundary)))
}

/// Makes the function that tells Scala about a click on the fixed element.
fn click_sender(on_event: Function) -> OnClick {
    Rc::new(move || {
        shim_core::log("click on the fixed element: calling on_event");
        // The spike has no protocol yet, so the batch is always empty.
        match on_event.call1(&JsValue::NULL, &Uint8Array::new_with_length(0)) {
            Ok(_) => shim_core::log("on_event returned"),
            Err(error) => shim_core::log(&format!("on_event threw an exception: {error:?}")),
        }
    })
}

/// Stores the callback. Call it before `start`.
///
/// Returns the status of an invalid argument when `on_event` is not a function.
#[wasm_bindgen(js_name = setCallbacks)]
pub fn set_callbacks(on_event: JsValue) -> i32 {
    guard(|boundary| boundary.set_on_event(on_event.dyn_into::<Function>().ok()))
}

/// Starts GPUI with one window, which is a canvas that fills the page, and returns at once.
///
/// The status 0 means that the start began. An error that occurs later goes to the browser
/// console. The spike does not read `config`.
#[wasm_bindgen]
pub fn start(_config: &[u8]) -> i32 {
    guard(|boundary| {
        let on_event = boundary.begin_start()?;
        shim_core::log("start: begin");
        shim_core::start(
            gpui_platform::single_threaded_web(),
            FrontEnd {
                fonts: vec![Cow::Borrowed(FONT)],
                on_click: click_sender(on_event),
                // The page owns the event loop, so there is no loop to end.
                on_app_end: Rc::new(|_cx| {}),
                // `shim_core` writes the failure to the browser console. The spike has no event
                // that can tell Scala about it.
                on_failure: Rc::new(|_error| {}),
            },
        );
        shim_core::log("start: Application::run returned");
        Ok(())
    })
}

/// Panics inside the shim, so that the browser test can see what the caller gets.
#[cfg(feature = "test-support")]
#[wasm_bindgen(js_name = testPanic)]
pub fn test_panic() -> i32 {
    guard(|_boundary| panic!("testPanic: this panic is the test of the error rule"))
}
