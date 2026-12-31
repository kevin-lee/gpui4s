//! The functions that `wasm-bindgen` exports to JavaScript.

use std::cell::RefCell;
use std::rc::Rc;

use gpui::ApplicationHandle;
use gpui4s_shim_core::app::Shim;
use gpui4s_shim_core::protocol::{PROTOCOL_VERSION, StartFailure, WindowId};
use gpui4s_shim_core::{self as shim_core};
use js_sys::{Function, Uint8Array};
use wasm_bindgen::prelude::*;

use crate::boundary::{Boundary, Status};
use crate::files;
use crate::held_keys;
use crate::platform::{self, Font, StartProblem};

/// The functions that Scala gives to `setCallbacks`.
#[derive(Clone)]
struct Callbacks {
    on_event: Function,
    on_request: Function,
}

/// The app of the page.
struct Running {
    shim: Rc<Shim>,
    /// GPUI ends when nobody has it.
    _gpui: ApplicationHandle,
}

thread_local! {
    static BOUNDARY: Boundary<Callbacks> = const { Boundary::new() };
    static RUNNING: RefCell<Option<Running>> = const { RefCell::new(None) };
    static LAST_ERROR: RefCell<String> = const { RefCell::new(String::new()) };
}

#[wasm_bindgen(module = "/js/before-unload.js")]
extern "C" {
    #[wasm_bindgen(js_name = askBeforeUnload)]
    fn ask_before_unload(asks: bool);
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
        // No later call can take the question away.
        ask_before_unload(false);
    }));
}

fn guard(body: impl FnOnce(&Boundary<Callbacks>) -> Result<(), Status>) -> i32 {
    // The browser has one thread, so the reference to the state is valid for the whole call. A
    // callback can call the shim again, because `Boundary` keeps no borrow during a call.
    BOUNDARY.with(|boundary| boundary.call(|| body(boundary)))
}

fn apply_to(shim: &Shim, batch: &[u8]) -> Result<(), Status> {
    shim.apply(batch).map_err(|error| {
        LAST_ERROR.set(error.to_string());
        Status::BatchRejected
    })?;
    ask_before_unload(shim.asks_before_close());
    Ok(())
}

/// Gives a batch to a callback. The array is a copy, because the memory of the shim can move.
fn call(callback: &Function, name: &str, batch: &[u8]) {
    if let Err(error) = callback.call1(&JsValue::NULL, &Uint8Array::from(batch)) {
        shim_core::warn(&format!(
            "The {name} callback threw an exception: {error:?}"
        ));
    }
}

fn new_shim(callbacks: Callbacks) -> Rc<Shim> {
    let Callbacks {
        on_event,
        on_request,
    } = callbacks;
    Shim::new(
        Rc::new(move |batch: &[u8]| call(&on_event, "event", batch)),
        // Scala does not wake the shim here.
        Rc::new(|| {}),
        Rc::new(move |request: &[u8]| call(&on_request, "request", request)),
        // The page owns the event loop, so there is no loop to end.
        Rc::new(|_cx| {
            ask_before_unload(false);
            files::disconnect();
            held_keys::disconnect();
        }),
        // No other part of a browser can ask the app to end.
        Rc::new(|_ends| {}),
    )
}

/// The version of the protocol.
#[wasm_bindgen(js_name = protocolVersion)]
pub fn protocol_version() -> u32 {
    PROTOCOL_VERSION
}

/// Stores the callback for a batch of events, and the one for a request that Scala must answer with
/// `apply` before it returns. Call it before `start`.
///
/// Returns the status of an invalid argument when one of them is not a function.
#[wasm_bindgen(js_name = setCallbacks)]
pub fn set_callbacks(on_event: JsValue, on_request: JsValue) -> i32 {
    let function = |value: JsValue| value.dyn_into::<Function>().ok();
    guard(|boundary| {
        boundary.set_callbacks(function(on_event).zip(function(on_request)).map(
            |(on_event, on_request)| Callbacks {
                on_event,
                on_request,
            },
        ))
    })
}

/// Starts GPUI with the first batch of commands, and returns at once. The window is a canvas that
/// GPUI adds to the body of the page and that has the size of the body.
///
/// The status 0 means that the start began. Then the event `WindowOpened` or `StartFailed` comes. No
/// event comes when the browser never answers the request for its graphics.
#[wasm_bindgen]
pub fn start(config: &[u8]) -> i32 {
    guard(|boundary| {
        let shim = new_shim(boundary.callbacks()?);
        apply_to(&shim, config)?;
        boundary.mark_started();
        files::connect(&shim);
        held_keys::connect();
        let gpui = platform::start(
            font(),
            {
                let shim = shim.clone();
                move |cx| shim.launch(cx)
            },
            {
                let shim = shim.clone();
                move |problem, cx| shim.start_failed(start_failure(problem), cx)
            },
        );
        RUNNING.set(Some(Running { shim, _gpui: gpui }));
        Ok(())
    })
}

/// The protocol has no own reason for the graphics. Without them no window opens, and the first
/// version of gpui4s has only the window 1.
fn start_failure(problem: StartProblem) -> StartFailure {
    match problem {
        StartProblem::NoGraphics(message) => StartFailure::WindowNotOpened {
            id: WindowId(1),
            message,
        },
        StartProblem::FontNotLoaded(message) => StartFailure::FontNotLoaded { message },
    }
}

fn running() -> Option<Rc<Shim>> {
    RUNNING.with_borrow(|running| running.as_ref().map(|running| running.shim.clone()))
}

/// Applies a batch of commands to the app. A batch with an error changes nothing. The window changes
/// soon after this call, or when the current event callback returns.
#[wasm_bindgen]
pub fn apply(batch: &[u8]) -> i32 {
    guard(|_boundary| {
        let shim = running().ok_or(Status::NotRunning)?;
        apply_to(&shim, batch)?;
        shim.show_soon();
        Ok(())
    })
}

/// The `File` object of the browser for the ID in a picked file, or `undefined` for an unknown ID. Scala reads the
/// content from it, so the bytes do not go through the shim.
#[wasm_bindgen(js_name = fileOf)]
pub fn file_of(id: f64) -> JsValue {
    files::file_of(id)
}

/// The reason of the last batch that the shim rejected.
#[wasm_bindgen(js_name = lastError)]
pub fn last_error() -> String {
    LAST_ERROR.with_borrow(Clone::clone)
}

#[cfg(not(feature = "test-support"))]
fn font() -> Font {
    Font::EMBEDDED
}

#[cfg(feature = "test-support")]
use test_functions::font;

/// The functions of the browser test.
#[cfg(feature = "test-support")]
mod test_functions {
    use std::cell::Cell;

    use super::*;

    thread_local! {
        static FONT: Cell<Font> = const { Cell::new(Font::EMBEDDED) };
    }

    pub fn font() -> Font {
        FONT.get()
    }

    /// Panics inside the shim, so that the browser test can see what the caller gets.
    #[wasm_bindgen(js_name = testPanic)]
    pub fn test_panic() -> i32 {
        guard(|_boundary| panic!("testPanic: this panic is the test of the error rule"))
    }

    /// The next `start` gets a font that is not valid.
    #[wasm_bindgen(js_name = testBreakFont)]
    pub fn test_break_font() {
        FONT.set(Font::BROKEN);
    }

    /// The IDs of the images that the last frame drew.
    #[wasm_bindgen(js_name = testDrawnImages)]
    pub fn test_drawn_images() -> Vec<f64> {
        let images = running().map_or(Vec::new(), |shim| shim.drawn_images());
        images.into_iter().map(|id| id as f64).collect()
    }

    /// The state of each text field, in the order of their nodes. Each one has 4 lines: the start of the
    /// selection, the cursor, the text of the Input Method Editor (IME) that is not finished, and the
    /// whole text.
    #[wasm_bindgen(js_name = testFields)]
    pub fn test_fields() -> Vec<String> {
        running().map_or(Vec::new(), |shim| {
            shim.field_states()
                .iter()
                .map(|field| field.to_lines())
                .collect()
        })
    }

    /// The texts of the last frame, from the root down.
    #[wasm_bindgen(js_name = testDrawnTexts)]
    pub fn test_drawn_texts() -> Vec<String> {
        running().map_or(Vec::new(), |shim| shim.drawn_texts())
    }
}
