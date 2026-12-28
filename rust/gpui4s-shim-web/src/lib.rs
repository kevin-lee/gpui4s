//! The web front end of the gpui4s shim: the `wasm-bindgen` functions that Scala.js calls.
//!
//! This is the spike of step 2 of the design. It has 2 of the 5 functions of section 4.2 of the
//! design, `setCallbacks` and `start`, and 1 of the 3 callbacks, `on_event`.
//!
//! The rules of the C front end apply here too, with 2 differences:
//!
//! - `start` returns before the window opens, because a browser cannot block. An error that occurs
//!   later goes to the browser console.
//! - `wasm32-unknown-unknown` cannot unwind on stable Rust, so this crate cannot catch a panic. The
//!   module `js/gpui4s-shim-web.js` catches it and returns the status of a panic. The panic hook
//!   marks the shim as panicked, and each later call returns that status too. A panic that occurs
//!   when the browser calls GPUI, for example during a draw, goes only to the browser console.

// The host build has only the tests of the state, so that `cargo test` runs them with no browser.
#[cfg(any(test, target_family = "wasm"))]
mod boundary;

#[cfg(target_family = "wasm")]
mod web;
