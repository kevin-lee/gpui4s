package gpui4s.spike.web

import scala.scalajs.js
import scala.scalajs.js.annotation.{JSImport, JSName}
import scala.scalajs.js.typedarray.Uint8Array

/** The functions of the Rust shim `gpui4s-shim-web` (`rust/gpui4s-shim-web/src/web.rs`).
  *
  * The module is `rust/gpui4s-shim-web/js/gpui4s-shim-web.js`. It calls the module that `wasm-bindgen` makes, and
  * returns the status 1 for a Rust panic. The import map of the page gives the file for the name `gpui4s-shim-web`.
  * Node.js has no import map, so a unit test must not use this object.
  *
  * Use [[ShimCall.run]] for each function that returns a status.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
@js.native
@JSImport("gpui4s-shim-web", JSImport.Namespace)
object ShimWeb extends js.Object {

  /** Loads the WebAssembly file of the shim. Each other function needs it first. */
  @JSName("default")
  def load(): js.Promise[js.Any] = js.native

  /** Stores the callback. Call it before [[start]]. The shim gives a batch of events to `onEvent`. */
  def setCallbacks(onEvent: js.Function1[Uint8Array, Unit]): Int = js.native

  /** Starts GPUI and returns before the window opens. The spike does not read `config`. */
  def start(config: Uint8Array): Int = js.native

}

/** The test function of the shim. It exists only when Cargo builds the shim with the feature `test-support`.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
@js.native
@JSImport("gpui4s-shim-web", JSImport.Namespace)
object ShimWebTest extends js.Object {

  /** Panics inside the shim. */
  def testPanic(): Int = js.native

}
