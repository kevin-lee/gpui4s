// The module that Scala.js imports as `gpui4s-shim-web`. It calls the module that `wasm-bindgen`
// makes, and gives the status 1 when the shim panics.
//
// A Rust panic ends in a WebAssembly trap, because `wasm32-unknown-unknown` cannot unwind on stable
// Rust. WebAssembly code cannot catch a trap, and the Scala code is WebAssembly on the WebAssembly
// output of Scala.js. So JavaScript must catch it. Each exported function that returns a status
// needs a line here.
import load, * as shim from "./gpui4s_shim_web.js";

/** `Status::Panic` in `src/boundary.rs`. */
const statusPanic = 1;

const catchPanic = (call) => (...args) => {
  try {
    return call(...args);
  } catch (error) {
    if (error instanceof WebAssembly.RuntimeError) return statusPanic;
    throw error;
  }
};

export default load;
export const protocolVersion = shim.protocolVersion;
export const setCallbacks = catchPanic(shim.setCallbacks);
export const start = catchPanic(shim.start);
export const apply = catchPanic(shim.apply);
export const lastError = shim.lastError;
// These exist only in a shim with the feature `test-support`.
export const testPanic = shim.testPanic && catchPanic(shim.testPanic);
export const testBreakFont = shim.testBreakFont;
export const testDrawnTexts = shim.testDrawnTexts;
export const testFields = shim.testFields;
export const testDrawnImages = shim.testDrawnImages;
