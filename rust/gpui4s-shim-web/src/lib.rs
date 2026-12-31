//! The web front end of the gpui4s shim: the `wasm-bindgen` functions that Scala.js calls.
//!
//! It has the functions of section 4.2 of the design, except for `g4s_wake`: a browser has one
//! thread for the page, so Scala calls its own code later and needs no help of the shim.
//!
//! The rules of the C front end apply here too, with these differences:
//!
//! - `start` returns before the window opens, because a browser cannot block. The events
//!   `WindowOpened` and `StartFailed` tell Scala what happened.
//! - Scala can call `apply` at each time, also outside a callback.
//! - `wasm32-unknown-unknown` cannot unwind on stable Rust, so this crate cannot catch a panic. The
//!   module `js/gpui4s-shim-web.js` catches it and returns the status of a panic. The panic hook
//!   marks the shim as panicked, and each later call returns that status too. A panic that occurs
//!   when the browser calls GPUI, for example during a draw, goes only to the browser console.
//! - The page can go away at each time. While a close question is set, the browser asks first
//!   (`js/before-unload.js`).

// The host build has only the tests of the state, so that `cargo test` runs them with no browser.
#[cfg(any(test, target_family = "wasm"))]
mod boundary;
#[cfg(any(test, target_family = "wasm"))]
mod key_name;

#[cfg(target_family = "wasm")]
mod files;
#[cfg(target_family = "wasm")]
mod held_keys;
#[cfg(target_family = "wasm")]
mod platform;
#[cfg(target_family = "wasm")]
mod web;
