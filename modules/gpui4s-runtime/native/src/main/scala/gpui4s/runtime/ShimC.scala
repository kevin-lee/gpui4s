package gpui4s.runtime

import scala.scalanative.unsafe.*

/** The C functions of the Rust shim `gpui4s-shim-c` (`rust/gpui4s-shim-c/src/lib.rs`).
  *
  * Call them only on the User Interface (UI) thread. On macOS, that is the main thread of the process.
  * [[ShimStatus]] reads the statuses.
  *
  * Scala Native links only the code that an app can reach. So a binary that does not use [[NativeBackend]], for example
  * the tests of this module, needs no Rust library.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
@extern
private[gpui4s] object ShimC {

  @name("g4s_protocol_version")
  def protocolVersion(): CUnsignedInt = extern

  /** Stores the callback of the calling thread. Its batch is valid only during the call. */
  @name("g4s_set_callbacks")
  def setCallbacks(onEvent: CFuncPtr2[Ptr[Byte], CSize, Unit]): CInt = extern

  /** Starts GPUI, and blocks until the app ends.
    *
    * `@blocking` tells the garbage collector that this thread runs foreign code for a long time.
    * Without it, a garbage collection on another thread waits for this thread.
    */
  @name("g4s_run")
  @blocking
  def run(config: Ptr[Byte], len: CSize): CInt = extern

  @name("g4s_apply")
  def applyBatch(batch: Ptr[Byte], len: CSize): CInt = extern

  /** Copies the reason of the last rejected batch, and gives the length of the whole text. */
  @name("g4s_last_error")
  def lastError(buffer: Ptr[Byte], capacity: CSize): CSize = extern

}
