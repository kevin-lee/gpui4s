package gpui4s.web.test

import cats.syntax.all.*
import gpui4s.core.Position
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Future, Promise}

/** An app that writes each mouse event of a box to the page.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object MouseTestApp extends Gpui4sApp[Future, Int, MouseTestApp.Msg] {

  enum Msg {
    case Mouse(line: String)
    case Ask
  }

  private val views: AtomicInteger = new AtomicInteger(0)

  def countViews: Int = views.get

  private val asked: Promise[Unit] = Promise[Unit]()

  /** Shows the question of `Cmd.quit`. */
  def ask(): Unit = {
    val _ = asked.trySuccess(())
  }

  override def window: WindowOptions = WindowOptions.titled("Mouse test")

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
        case (Msg.Mouse(line), model) =>
          TestPage.addMouse(line)
          (model + 1, Cmd.none)
        case (Msg.Ask, model) => (model, Cmd.quit)
      },
      view = view,
      subscriptions = _ => Sub.none,
    )

  /** The box is at this place, from the padding below. */
  private val left: Int = 40
  private val top: Int  = 80

  private def at(position: Position): String =
    s"${(position.x.value.toInt - left).show},${(position.y.value.toInt - top).show}"

  private def view(model: Int): Element[Msg] = {
    val _ = views.incrementAndGet()
    div
      .size(Fraction(1f))
      .bg(Color.rgb(0xf5f5f5))
      .px(left.px)(
        div.h(top.px)(text("Mouse test"), text(s"Events: ${model.show}")),
        div
          .w(200.px)
          .h(100.px)
          .bg(Color.rgb(0x2e7d32))
          .onMouseDownWith(down => Msg.Mouse(s"down ${down.button.show} ${down.count.show}").some)
          .onMouseUpWith(up => Msg.Mouse(s"up ${up.button.show} ${up.count.show}").some)
          .onMouseMove(move => Msg.Mouse(s"move ${at(move.position)}"))
          .onHover(hover => Msg.Mouse(s"hover ${hover.show}"))
          .onScroll { scroll =>
            scroll.delta match {
              case ScrollDelta.InPixels(_, y) => Msg.Mouse(s"scroll ${y.value.toInt.show}")
              case ScrollDelta.InLines(_, y) => Msg.Mouse(s"scroll lines ${y.value.toInt.show}")
            }
          },
      )
  }

}
