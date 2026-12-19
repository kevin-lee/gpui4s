package gpui4s.spike.desktop

import cats.syntax.all.*

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import scala.scalanative.unsafe.*
import scala.util.control.NonFatal

/** The Scala side of the `on_event` callback of the shim.
  *
  * A `CFuncPtr` cannot capture a value. So [[onEvent]] is one static function pointer,
  * and the function reads and writes the state of this object.
  *
  * Each call allocates objects and runs a garbage collection ([[GcWork.allocateAndCollect]]).
  * The shim calls it on the User Interface (UI) thread, from inside the `@blocking` call of the shim.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object EventCallback {

  /** What one call of `on_event` did.
    *
    * @param number the number of this call, from 1
    * @param threadName the name of the thread that ran the callback
    * @param threadId the ID of the thread that ran the callback
    * @param batchLength the length of the batch that the shim gave. The spike has no protocol, so it is 0
    * @param correctBytes the result of [[GcWork.allocateAndCollect]] in this call
    */
  final case class Call(number: Int, threadName: String, threadId: Long, batchLength: Long, correctBytes: Long)

  private val callCounter: AtomicInteger = new AtomicInteger(0)

  private val lastCallRef: AtomicReference[Option[Call]] = new AtomicReference(none[Call])

  private val lastFailureRef: AtomicReference[Option[String]] = new AtomicReference(none[String])

  private val listenerRef: AtomicReference[Call => Unit] = new AtomicReference(_ => ())

  /** The number of calls of `on_event` since the start or the last [[reset]]. */
  def callCount: Int = callCounter.get()

  def lastCall: Option[Call] = lastCallRef.get()

  /** The message of the last exception that the callback caught, if there was one. */
  def lastFailure: Option[String] = lastFailureRef.get()

  /** Sets the function that gets each [[Call]]. It runs on the UI thread, inside the callback. */
  def setListener(listener: Call => Unit): Unit = listenerRef.set(listener)

  /** Sets the state back to the state at the start, with no listener. */
  def reset(): Unit = {
    callCounter.set(0)
    lastCallRef.set(none[Call])
    lastFailureRef.set(none[String])
    listenerRef.set(_ => ())
  }

  /** The function pointer for `g4s_set_callbacks`. It captures no value. */
  val onEvent: CFuncPtr2[Ptr[Byte], CSize, Unit] =
    CFuncPtr2.fromScalaFunction((_: Ptr[Byte], len: CSize) => handle(len.toLong))

  /** Handles one call. An exception must not go back into the shim, so this function catches it. */
  private def handle(batchLength: Long): Unit =
    try {
      val thread       = Thread.currentThread()
      val correctBytes = GcWork.allocateAndCollect()
      val call = Call(callCounter.incrementAndGet(), thread.getName, thread.threadId(), batchLength, correctBytes)
      lastCallRef.set(call.some)
      listenerRef.get()(call)
    } catch {
      case NonFatal(error) =>
        lastFailureRef.set(Option(error.getMessage).getOrElse(error.getClass.getName).some)
    }

}
