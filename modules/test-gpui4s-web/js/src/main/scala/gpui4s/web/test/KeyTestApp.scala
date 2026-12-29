package gpui4s.web.test

import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import scala.concurrent.{Future, Promise}

/** An app that writes each key event and each change of the focus to the page.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object KeyTestApp extends Gpui4sApp[Future, Int, KeyTestApp.Msg] {

  enum Msg {
    case Event(line: String)
    case FocusLast
    case Ask
  }

  private val asked: Promise[Unit] = Promise[Unit]()

  /** Shows the question of `Cmd.quit`. */
  def ask(): Unit = {
    val _ = asked.trySuccess(())
  }

  private val last: FocusHandle = FocusHandle(Key("last"))

  override def window: WindowOptions = WindowOptions.titled("Key test")

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  /** The model is the number of events. */
  override def program: Program[Future, Int, Msg] =
    Program(
      // This work never ends, so `Cmd.quit` shows the question.
      init = (
        0,
        Cmd.effect(asked.future.map(_ => Msg.Ask)(using scala.concurrent.ExecutionContext.parasitic)) |+|
          Cmd.effect(Promise[Msg]().future).askBeforeClose,
      ),
      update = {
        case (Msg.Event(line), model) =>
          TestPage.addEvent(line)
          (model + 1, Cmd.none)
        case (Msg.FocusLast, model) => (model, Cmd.focus(last))
        case (Msg.Ask, model) => (model, Cmd.quit)
      },
      view = view,
      subscriptions = _ => Sub.none,
    )

  private def line(keystroke: Keystroke): String =
    s"${keystroke.key.value}/${keystroke.char.getOrElse("-")}/" +
      keystroke.modifiers.map(_.show).toList.sorted.mkString("+")

  // With the name `Element` of `gpui4s.ui` in the type, Scala finds each extension method 2 times.
  private def box(name: String): gpui4s.core.Element.Div[Msg] =
    div(text(name))
      .w(200.px)
      .h(40.px)
      .bg(Color.rgb(0xe0e0e0))
      .focusVisible(Style.empty.bg(Color.rgb(0x2e7d32)))
      .onFocus(Msg.Event(s"focus $name"))
      .onBlur(Msg.Event(s"blur $name"))

  private def view(model: Int): Element[Msg] =
    div
      .size(Fraction(1f))
      .bg(Color.rgb(0xf5f5f5))
      .px(40.px)
      .onKeyDownWith { down =>
        down.keystroke.key match {
          case KeyName.End => Msg.FocusLast.some
          case _ => none
        }
      }(
        text("Key test"),
        text(s"Events: ${model.show}"),
        box("first")
          .tabIndex(0)
          .onKeyDownWith(down => Msg.Event(s"down ${line(down.keystroke)}/${down.press.show}").some)
          .onKeyUpWith(up => Msg.Event(s"up ${line(up.keystroke)}").some),
        box("second").tabIndex(0).onClickWith(click => Msg.Event(s"click ${click.source.show}").some),
        box("last").trackFocus(last),
      )

}
