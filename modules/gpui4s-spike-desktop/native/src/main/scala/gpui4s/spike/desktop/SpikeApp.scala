package gpui4s.spike.desktop

import cats.syntax.all.*

import scala.concurrent.duration.*
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** The `main` of the desktop spike (step 1 of the design).
  *
  * It starts a second thread that runs garbage collections, gives the callback to the shim,
  * and calls `g4s_run` on the main thread. `g4s_run` opens one GPUI window with one fixed element
  * and blocks until the last window closes.
  *
  * It prints one line for each step, so that a person can paste the output of a run.
  * The lines of the shim start with `[shim]`, and the lines of this code start with `[scala]`.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object SpikeApp {

  private val WorkerSettings: GcWorker.Settings =
    GcWorker.Settings(pause = 10.milliseconds, progressEvery = 200L)

  private def log(message: String): Unit = {
    println(s"[scala] $message")
    System.out.flush()
  }

  private def describe(call: EventCallback.Call, worker: GcWorker): String =
    s"on_event #${call.number.show}: thread='${call.threadName}', batch length=${call.batchLength.show}, " +
      s"allocated and collected, correct bytes=${call.correctBytes.show} of ${GcWork.TotalBytes.show}, " +
      s"gc worker collections=${worker.collectionCount.show}"

  /** Calls `g4s_run`. The spike has no configuration, so the length of the configuration is 0. */
  private def runShim(): Either[ShimError, Unit] = {
    val noConfig = stackalloc[Byte]()
    ShimError.fromStatus(ShimC.run(noConfig, 0.toCSize))
  }

  def main(args: Array[String]): Unit = {
    log(s"main: start on the thread '${Thread.currentThread().getName}'")

    val worker = GcWorker.start(
      WorkerSettings,
      count => log(s"gc worker: ${count.show} collections so far"),
    )
    log("main: started the gc worker thread")

    EventCallback.setListener(call => log(describe(call, worker)))

    val result = for {
      _ <- ShimError.fromStatus(ShimC.setCallbacks(EventCallback.onEvent))
      _ = log("main: g4s_set_callbacks returned OK")
      _ = log("main: calling g4s_run, which blocks until the last window closes")
      _ <- runShim()
    } yield ()

    log(s"main: the shim returned ${result.fold(error => s"an error: ${error.message}", _ => "OK")}")

    val collections = worker.stop()
    log(
      s"main: the gc worker stopped after ${collections.show} collections, " +
        s"incorrect collections=${worker.incorrectRuns.show}, callbacks=${EventCallback.callCount.show}"
    )

    result match {
      case Right(()) =>
        log("main: end with exit code 0")
      case Left(_) =>
        log("main: end with exit code 1")
        sys.exit(1)
    }
  }

}
