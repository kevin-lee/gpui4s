package gpui4s.spike.web

import cats.syntax.all.*

import scala.concurrent.ExecutionContext
import scala.scalajs.LinkingInfo
import scala.scalajs.concurrent.JSExecutionContext
import scala.scalajs.js
import scala.scalajs.js.typedarray.Uint8Array
import scala.util.{Failure, Success}

/** The `main` of the web spike (step 2 of the design).
  *
  * It loads the shim, gives the callback to it, and starts GPUI. `main` returns, and the browser owns the event loop.
  * It writes one line for each step to the page and to the browser console. The browser test
  * (`modules/gpui4s-spike-web/js/browser/browser-test.mjs`) reads these lines.
  *
  * With `?checks` in the address of the page, it also calls the shim in wrong ways and shows the typed errors.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object SpikeWebApp {

  private given executionContext: ExecutionContext = JSExecutionContext.queue

  private val OutputName: String = if (LinkingInfo.isWebAssembly) "WebAssembly" else "JavaScript"

  private def log(message: String): Unit = {
    val line = s"[scala] $message"
    println(line)
    val _    = js.Dynamic.global.document.getElementById("scala-log").append(s"$line\n")
  }

  private def describe(result: Either[ShimError, Unit]): String =
    result.fold(error => s"${error.productPrefix}: ${error.message}", _ => "OK")

  private val onEvent: js.Function1[Uint8Array, Unit] = EventCallback.make(
    call => log(s"on_event #${call.number.show}: batch length=${call.batchLength.show}, output=$OutputName"),
    error => log(s"on_event failed: ${ShimCall.describe(error)}"),
  )

  /** The spike has no configuration, so the configuration has no bytes. */
  private def start(): Either[ShimError, Unit] = ShimCall.run(ShimWeb.start(new Uint8Array(0)))

  private def setCallbacksAndStart(): Either[ShimError, Unit] = for {
    _ <- ShimCall.run(ShimWeb.setCallbacks(onEvent))
    _ <- start()
  } yield ()

  private def runWithChecks(): Unit = {
    log(s"check start without callbacks: ${describe(start())}")
    log(s"start: ${describe(setCallbacksAndStart())}")
    log(s"check second start: ${describe(start())}")
    log(s"check panic: ${describe(ShimCall.run(ShimWebTest.testPanic()))}")
    log(s"check start after the panic: ${describe(start())}")
  }

  /** The part of the address of the page after the path, for example `?checks`. */
  private def hasChecks: Boolean = (js.Dynamic.global.location.search: Any) match {
    case search: String => search === "?checks"
    case _ => false
  }

  def main(args: Array[String]): Unit = {
    log(s"main: begin, output=$OutputName")
    ShimWeb.load().toFuture.onComplete {
      case Success(_) =>
        log("the shim is loaded")
        if (hasChecks) runWithChecks() else log(s"start: ${describe(setCallbacksAndStart())}")
      case Failure(error) =>
        log(s"start: ${describe(ShimError.NotLoaded(ShimCall.describe(error)).asLeft[Unit])}")
    }
    log("main: end")
  }

}
