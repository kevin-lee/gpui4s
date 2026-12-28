package gpui4s.spike.web

import java.util.concurrent.atomic.AtomicInteger
import scala.scalajs.js
import scala.scalajs.js.typedarray.Uint8Array
import scala.util.control.NonFatal

/** The Scala side of the `on_event` callback of the shim.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object EventCallback {

  /** One call of `on_event`.
    *
    * @param number the number of this call, from 1
    * @param batchLength the length of the batch that the shim gave. The spike has no protocol, so it is 0
    */
  final case class Call(number: Int, batchLength: Int)

  /** Makes a callback for `setCallbacks`. An exception must not go back into the shim, so `onFailure` gets it. */
  def make(onCall: Call => Unit, onFailure: Throwable => Unit): js.Function1[Uint8Array, Unit] = {
    val counter = new AtomicInteger(0)
    (batch: Uint8Array) =>
      try onCall(Call(counter.incrementAndGet(), batch.length))
      catch {
        case NonFatal(error) => onFailure(error)
      }
  }

}
