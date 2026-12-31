package gpui4s.web.test

import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.{Backend, BackendError, ShimWeb, WebBackend}

import scala.scalajs.concurrent.JSExecutionContext

/** The `main` of the test page. The address selects what it does.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object WebTestMain {

  def main(args: Array[String]): Unit = {
    TestPage.install(
      WebTestApp.finishSaves,
      () => WebTestApp.countSaves,
      () => MouseTestApp.countViews,
      () => ListTestApp.countRows,
      () => {
        // Only one of the 2 runs.
        MouseTestApp.ask()
        KeyTestApp.ask()
      },
    )
    TestPage.search match {
      case "?checks" => WebBackend.load().foreach(_.foreach(runChecks))(JSExecutionContext.queue)
      case "?broken-font" =>
        ShimWeb
          .load()
          .toFuture
          .foreach { _ =>
            ShimWebTest.testBreakFont()
            WebTestApp.main(args)
          }(JSExecutionContext.queue)
      case "?mouse" => MouseTestApp.main(args)
      case "?keys" => KeyTestApp.main(args)
      case "?text" | "?text-slow" => TextTestApp.main(args)
      case "?actions" => ActionTestApp.main(args)
      case "?list" => ListTestApp.main(args)
      case "?layers" => LayerTestApp.main(args)
      case "?missing" => MissingTestApp.main(args)
      case "?files" => FileTestApp.main(args)
      case "?images" => ImageTestApp.main(args)
      case _ => WebTestApp.main(args)
    }
  }

  /** Uses the backend in wrong ways, and writes the typed results. */
  private def runChecks(backend: Backend): Unit = {
    val callbacks                            = Backend.Callbacks(_ => (), () => (), _ => ())
    val config                               = CommandCodec.encode(
      List(
        Command.CreateNode(NodeId(1L), NodeKind.Div),
        Command.OpenWindow(WindowId(1L), WindowRole.Main, WindowOptions.titled("checks"), NodeId(1L)),
      )
    )
    val valid                                = CommandCodec.encode(List(Command.SetWindowTitle(WindowId(1L), "new")))
    val notValid                             = CommandCodec.encode(List(Command.RemoveNode(NodeId(9L))))
    def start(batch: Array[Byte]): Unit      = log("start", backend.start(batch, callbacks))
    def applyBatch(batch: Array[Byte]): Unit = log("apply", backend.apply(batch))

    applyBatch(valid)
    start(notValid)
    start(config)
    start(config)
    applyBatch(notValid)
    applyBatch(valid)
    TestPage.addLog(s"panic: ${ShimWebTest.testPanic().show}")
    applyBatch(valid)
    start(config)
  }

  private def log(name: String, result: Either[BackendError, Unit]): Unit =
    TestPage.addLog(s"$name: ${result.fold(_.show, _ => "OK")}")

}
