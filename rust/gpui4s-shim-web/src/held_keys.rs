//! Lets a key with Command work when it ends the text of the Input Method Editor (IME). The listeners are in
//! `js/held-keys.js`, and the rule for the keys is in [`crate::key_name`].

use std::cell::RefCell;

use js_sys::Function;
use wasm_bindgen::prelude::*;

use crate::key_name::{Press, shortcut_name};

#[wasm_bindgen(module = "/js/held-keys.js")]
extern "C" {
    #[wasm_bindgen(js_name = holdKeys)]
    fn hold_keys(name_of: &JsValue) -> Function;
}

thread_local! {
    /// Ends the listeners.
    static STOP: RefCell<Option<Function>> = const { RefCell::new(None) };
}

/// Call it one time, before the launch of the app.
pub fn connect() {
    let name_of = Closure::<dyn Fn(String, String, bool, bool, bool, bool) -> Option<String>>::new(
        |key: String, code: String, meta, control, alt, shift| {
            shortcut_name(Press {
                key: &key,
                code: &code,
                meta,
                control,
                alt,
                shift,
            })
        },
    );
    STOP.set(Some(hold_keys(&name_of.into_js_value())));
}

/// Ends the listeners, because the app ended.
pub fn disconnect() {
    if let Some(stop) = STOP.take() {
        let _ = stop.call0(&JsValue::NULL);
    }
}
