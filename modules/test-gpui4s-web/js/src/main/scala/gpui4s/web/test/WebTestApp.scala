package gpui4s.web.test

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import cats.syntax.all.*
import gpui4s.ce3.given
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration.*

/** An app with `IO` that the browser test controls. The page decides when the work of "Save" ends.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object WebTestApp extends Gpui4sApp[IO, WebTestApp.Model, WebTestApp.Msg] {

  /** @param opened if the first command ran, which waits for the event `WindowOpened`
    * @param saves  the ends of the work of "Save", the last one first
    */
  final case class Model(opened: Opened, results: Int, saves: List[String])

  enum Opened {
    case No
    case Yes
  }

  enum Msg {
    case WindowOpened
    case Start(count: Int)
    case Result
    case Save
    case SaveDone(result: Either[Throwable, Unit])
    case Quit
    case QuitNow
    case Panic
  }

  private type SaveDone = Either[Throwable, Unit] => Unit

  private val runningSaves: AtomicReference[List[SaveDone]] = new AtomicReference(List.empty)

  /** An `IO` starts a moment after the click. */
  def countSaves: Int = runningSaves.get.length

  def finishSaves(succeeds: Boolean): Unit =
    runningSaves
      .getAndSet(List.empty)
      .foreach(done => done(Either.cond(succeeds, (), new RuntimeException("the disk is full"))))

  private val save: IO[Unit] = IO.async_[Unit] { done =>
    val _ = runningSaves.updateAndGet(done :: _)
  }

  override def window: WindowOptions = WindowOptions.titled("Web test")

  override def closeQuestion: CloseQuestion = CloseQuestion.default.copy(message = "Saving")

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  override def program: Program[IO, Model, Msg] =
    Program(
      init = (Model(Opened.No, 0, List.empty), Cmd.effect(IO.pure(Msg.WindowOpened))),
      update = update,
      view = view,
      subscriptions = _ => Sub.none,
    )

  private def update(msg: Msg, model: Model): (Model, Cmd[IO, Msg]) = msg match {
    case Msg.WindowOpened => (model.copy(opened = Opened.Yes), Cmd.none)
    case Msg.Start(count) => (model, List.fill(count)(Cmd.effect(IO.sleep(10.millis).as(Msg.Result))).combineAll)
    case Msg.Result => (model.copy(results = model.results + 1), Cmd.none)
    case Msg.Save => (model, Cmd.attempt(save)(Msg.SaveDone(_)).askBeforeClose)
    case Msg.SaveDone(result) =>
      (model.copy(saves = result.fold(_.getMessage, _ => "saved") :: model.saves), Cmd.none)
    case Msg.Quit => (model, Cmd.quit)
    case Msg.QuitNow => (model, Cmd.quitNow)
    // The shim refuses the batch that shows the result.
    case Msg.Panic => (model, Cmd.effect(IO(ShimWebTest.testPanic()).as(Msg.Result)))
  }

  private def view(model: Model): Element[Msg] = {
    val opened = model.opened match {
      case Opened.No => "Not opened"
      case Opened.Yes => "Opened"
    }
    div
      .flex
      .flexCol
      .gap(8.px)
      .p(16.px)
      .bg(Color.rgb(0xf5f5f5))
      .textColor(Color.rgb(0x212121))
      .textSize(18.px)(
        text(opened),
        text(s"Results: ${model.results.show}"),
        text(s"Saves: ${model.saves.mkString(", ")}"),
        // IBM Plex Sans has no Korean, so the font of the browser draws it.
        div.textColor(Color.rgb(0xd50000))(text("한글")),
        div
          .flex
          .gap(8.px)(
            testButton("One", Msg.Start(1)),
            testButton("Many", Msg.Start(200)),
            testButton("Save", Msg.Save),
            testButton("Quit", Msg.Quit),
            testButton("Quit now", Msg.QuitNow),
            testButton("Panic", Msg.Panic),
          ),
      )
  }

  private def testButton(label: String, msg: Msg): Element[Msg] =
    button(label)
      .withStyle(Style.empty.px(12.px).py(6.px).bg(Color.rgb(0x2e7d32)).textColor(Color.rgb(0xffffff)))
      .onClick(msg)

}
