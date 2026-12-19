package gpui4s.spike.desktop

import scala.scalanative.unsafe.*

/** The C functions of the Rust shim `gpui4s-shim-c` (`rust/gpui4s-shim-c/src/lib.rs`).
  *
  * Thread rule of the design: call these functions only on the User Interface (UI) thread.
  * On macOS, that is the main thread of the process.
  * Each function returns a status that [[ShimError.fromStatus]] reads.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
@extern
object ShimC {

  /** Stores the callback of the calling thread. Call it before [[run]].
    *
    * The C type of `onEvent` is `void (*)(const uint8_t *batch, size_t len)`.
    * The shim calls it on the UI thread. `batch` is valid only during the call.
    */
  @name("g4s_set_callbacks")
  def setCallbacks(onEvent: CFuncPtr2[Ptr[Byte], CSize, Unit]): CInt = extern

  /** Starts GPUI with one window, and blocks until the last window closes.
    *
    * `@blocking` tells the garbage collector that this thread runs foreign code for a long time.
    * Without it, a garbage collection on another thread waits for this thread.
    * The spike does not read `config`.
    */
  @name("g4s_run")
  @blocking
  def run(config: Ptr[Byte], len: CSize): CInt = extern

}
