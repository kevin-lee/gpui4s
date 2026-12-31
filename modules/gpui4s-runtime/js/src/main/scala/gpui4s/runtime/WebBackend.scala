package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.PlatformFeature

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{ExecutionContext, Future}
import scala.scalajs.concurrent.JSExecutionContext
import scala.scalajs.js
import scala.scalajs.js.typedarray.{int8Array2ByteArray, Int8Array, Uint8Array}
import scala.util.{Failure, Success}

/** The backend for a browser. It calls the Rust shim, which draws with GPUI on a canvas.
  *
  * [[WebBackend.load]] makes it, because the browser must load the shim first.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class WebBackend private[gpui4s] (shim: ShimWebFunctions) extends Backend {

  /** GPUI has no menu bar in a browser, and only 1 window for each page. */
  override def missing: Set[PlatformFeature] = Set(PlatformFeature.Menus, PlatformFeature.MoreWindows)

  override val files: FileAccess = new BrowserFiles(shim)

  private val wakes: AtomicReference[WebBackend.Wakes] = new AtomicReference(WebBackend.Wakes.NotStarted)

  override def protocolVersion: Int = shim.protocolVersion()

  /** It returns before the window opens. The events `WindowOpened` and `StartFailed` tell what happened. */
  override def start(config: Array[Byte], callbacks: Backend.Callbacks): Either[BackendError, Unit] = {
    // An exception that goes into the shim leaves GPUI in the middle of its work.
    val onEvent: js.Function1[Uint8Array, Unit]   =
      batch => WebBackend.catching("event")(callbacks.onEvent(WebBackend.fromUint8Array(batch)))
    val onRequest: js.Function1[Uint8Array, Unit] =
      request => WebBackend.catching("request")(callbacks.onRequest(WebBackend.fromUint8Array(request)))
    for {
      _ <- result(shim.setCallbacks(onEvent, onRequest))
      _ <- result(shim.start(WebBackend.toUint8Array(config)))
    } yield wakes.set(WebBackend.Wakes.Idle(callbacks))
  }

  override def apply(batch: Array[Byte]): Either[BackendError, Unit] =
    result(shim.applyBatch(WebBackend.toUint8Array(batch)))

  /** A page has one thread, so this needs no call of the shim. `onWake` runs in a microtask: after the current code, and
    * also at once in a hidden tab, where a browser makes timers slow.
    */
  override def wake(): Unit = wakes.get match {
    case WebBackend.Wakes.Idle(callbacks) =>
      wakes.set(WebBackend.Wakes.Waiting)
      JSExecutionContext.queue.execute { () =>
        // The change comes first, so a wake from inside `onWake` is not lost.
        wakes.set(WebBackend.Wakes.Idle(callbacks))
        WebBackend.catching("wake")(callbacks.onWake())
      }
    case WebBackend.Wakes.Waiting | WebBackend.Wakes.NotStarted => ()
  }

  private def result(status: => Int): Either[BackendError, Unit] =
    Either
      .catchNonFatal(status)
      .leftMap(error => BackendError.UnexpectedException(WebBackend.describe(error)))
      .flatMap(ShimStatus.toResult(_)(shim.lastError()))
}
object WebBackend {

  private enum Wakes {
    case NotStarted
    case Idle(callbacks: Backend.Callbacks)

    /** The microtask that calls `onWake` did not run yet. */
    case Waiting
  }

  /** Loads the shim. The `Future` does not fail. */
  def load(): Future[Either[BackendError, Backend]] = loadWith(ShimWeb.load(), ShimWebFunctions.OfShim)

  private[gpui4s] def loadWith(
    load: => js.Promise[js.Any],
    shim: ShimWebFunctions,
  ): Future[Either[BackendError, Backend]] = {
    given ExecutionContext = JSExecutionContext.queue
    Future.delegate(load.toFuture).transform {
      case Success(_) => Success(new WebBackend(shim).asRight)
      case Failure(error) => Success(BackendError.NotLoaded(describe(error)).asLeft)
    }
  }

  private def catching(name: String)(body: => Unit): Unit =
    Either.catchNonFatal(body) match {
      case Right(()) => ()
      case Left(error) => System.err.println(s"[gpui4s] The $name callback failed: ${error.toString}")
    }

  /** The message of the exception, or its class name when it has no message. */
  private[runtime] def describe(error: Throwable): String =
    Option(error.getMessage).filter(_.nonEmpty).getOrElse(error.getClass.getName)

  private[runtime] def toUint8Array(bytes: Array[Byte]): Uint8Array = {
    val copy = js.typedarray.byteArray2Int8Array(bytes)
    new Uint8Array(copy.buffer, copy.byteOffset, copy.length)
  }

  private def fromUint8Array(bytes: Uint8Array): Array[Byte] =
    int8Array2ByteArray(new Int8Array(bytes.buffer, bytes.byteOffset, bytes.length))

}
