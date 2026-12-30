package gpui4s.web.test

import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import scala.annotation.tailrec
import scala.concurrent.Future

/** An app with a text field that writes each change to the page.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object TextTestApp extends Gpui4sApp[Future, String, TextTestApp.Msg] {

  enum Msg {
    case Typed(text: String)
    case Enter
    case Copy
    case Read
    case Got(line: String)
  }

  override def window: WindowOptions = WindowOptions.titled("Text test")

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  /** The model is the text. The page `?text-slow` needs 20 milliseconds for each change, and makes the text upper case.
    */
  override def program: Program[Future, String, Msg] =
    Program(
      init = ("", Cmd.none),
      update = {
        case (Msg.Typed(text), _) =>
          TestPage.addEvent(s"text $text")
          if (TestPage.search === "?text-slow") {
            work()
            (text.map(_.toUpper), Cmd.none)
          } else {
            (text, Cmd.none)
          }
        case (Msg.Enter, model) =>
          TestPage.addEvent("enter")
          (model, Cmd.none)
        case (Msg.Copy, model) => (model, Cmd.writeClipboard(s"copy of $model"))
        case (Msg.Read, model) =>
          (
            model,
            Cmd.readClipboard {
              case Right(text) => Msg.Got(text.fold("nothing")(text => s"text $text"))
              case Left(ClipboardError.Unavailable) => Msg.Got("unavailable")
              case Left(ClipboardError.Denied(_)) => Msg.Got("denied")
            },
          )
        case (Msg.Got(line), model) =>
          TestPage.addEvent(s"clipboard: $line")
          (model, Cmd.none)
      },
      view = view,
      subscriptions = _ => Sub.none,
    )

  /** The page has one thread, so a busy loop is what a slow `update` does. */
  private def work(): Unit = {
    val end        = System.nanoTime() + 20000000L
    @tailrec
    def go(): Unit = if (System.nanoTime() < end) go() else ()
    go()
  }

  private def action(label: String, msg: Msg): Element[Msg] =
    button(label).p(10.px).w(100.px).bg(Color.rgb(0x2e7d32)).textColor(Color.rgb(0xffffff)).onClick(msg)

  private def view(model: String): Element[Msg] =
    div
      .flex
      .flexCol
      .gap(10.px)
      .size(Fraction(1f))
      .bg(Color.rgb(0xffffff))
      .p(20.px)(
        textField(model)
          .placeholder("Type here")
          .w(300.px)
          .p(10.px)
          .bg(Color.rgb(0xe3f2fd))
          .onTextChanged(Msg.Typed(_))
          .onKeyDown(KeyName.Enter, Msg.Enter),
        action("Copy", Msg.Copy),
        action("Read", Msg.Read),
        text(s"Model: $model"),
      )

}
