package gpui4s.runtime

import scala.scalajs.js
import scala.scalajs.js.annotation.{JSImport, JSName}
import scala.scalajs.js.typedarray.{ArrayBuffer, Uint8Array}

/** The functions of the Rust shim `gpui4s-shim-web` (`rust/gpui4s-shim-web/src/web.rs`).
  *
  * The module is `rust/gpui4s-shim-web/js/gpui4s-shim-web.js`. It calls the module that `wasm-bindgen` makes, and returns
  * the status 1 for a Rust panic, because WebAssembly code cannot catch one. [[ShimStatus]] reads the statuses. The shim
  * has no function for a wake, because a page has one thread.
  *
  * The import map or the bundler of the page gives the file for the name `gpui4s-shim-web`. Node.js has no import map, so
  * a unit test must not use this object. Scala.js imports the module only when an app uses the object.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
@js.native
@JSImport("gpui4s-shim-web", JSImport.Namespace)
private[gpui4s] object ShimWeb extends js.Object {

  /** Loads the WebAssembly file of the shim. Each other function needs it first. */
  @JSName("default")
  def load(): js.Promise[js.Any] = js.native

  def protocolVersion(): Int = js.native

  /** Stores the callbacks. The array that they get is a copy, so Scala can keep it. */
  def setCallbacks(onEvent: js.Function1[Uint8Array, Unit], onRequest: js.Function1[Uint8Array, Unit]): Int = js.native

  /** Starts GPUI with the first batch, and returns before the window opens. */
  def start(config: Uint8Array): Int = js.native

  @JSName("apply")
  def applyBatch(batch: Uint8Array): Int = js.native

  /** The reason of the last rejected batch. */
  def lastError(): String = js.native

  /** The file with the ID in a `PickedFile`. */
  def fileOf(id: Double): js.UndefOr[BrowserFile] = js.native

  /** Starts a download. The browser gets a copy of the bytes. */
  def downloadFile(name: String, bytes: Uint8Array): Unit = js.native

}

/** The functions of the type `File` of a browser that [[BrowserFiles]] uses. */
@js.native
private[gpui4s] trait BrowserFile extends js.Object {
  val size: Double = js.native

  /** The part from `start` to `end`, which is not in it. It reads nothing. */
  def slice(start: Double, end: Double): BrowserFile = js.native

  def arrayBuffer(): js.Promise[ArrayBuffer] = js.native
}

/** The functions of [[ShimWeb]] that work after it is loaded. A test can give other ones to [[WebBackend]].
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[gpui4s] trait ShimWebFunctions {
  def protocolVersion(): Int
  def setCallbacks(onEvent: js.Function1[Uint8Array, Unit], onRequest: js.Function1[Uint8Array, Unit]): Int
  def start(config: Uint8Array): Int
  def applyBatch(batch: Uint8Array): Int
  def lastError(): String
  def fileOf(id: Double): js.UndefOr[BrowserFile]
  def downloadFile(name: String, bytes: Uint8Array): Unit
}
private[gpui4s] object ShimWebFunctions {

  object OfShim extends ShimWebFunctions {
    override def protocolVersion(): Int             = ShimWeb.protocolVersion()
    override def setCallbacks(
      onEvent: js.Function1[Uint8Array, Unit],
      onRequest: js.Function1[Uint8Array, Unit],
    ): Int                                          = ShimWeb.setCallbacks(onEvent, onRequest)
    override def start(config: Uint8Array): Int     = ShimWeb.start(config)
    override def applyBatch(batch: Uint8Array): Int = ShimWeb.applyBatch(batch)
    override def lastError(): String                = ShimWeb.lastError()

    override def fileOf(id: Double): js.UndefOr[BrowserFile]         = ShimWeb.fileOf(id)
    override def downloadFile(name: String, bytes: Uint8Array): Unit = ShimWeb.downloadFile(name, bytes)
  }
}
