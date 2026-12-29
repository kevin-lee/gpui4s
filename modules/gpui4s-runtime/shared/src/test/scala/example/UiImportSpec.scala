package example

import cats.Id
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

/** Uses each name of `gpui4s.ui` as an app does, with one import of gpui4s.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object UiImportSpec extends Properties {

  override def tests: List[Test] = List(
    example("one import is enough for an app", testApp),
    example("a titled window has 900 x 750 pixels", testTitled),
    example("a command and the text of the close question need no other import", testClose),
    example("the import does not bring the packages of gpui4s", testPackages),
  )

  private object App extends AppEntry[Id, Int, Int] {
    override def window: WindowOptions          = WindowOptions.titled("app")
    override def closeQuestion: CloseQuestion   = CloseQuestion.default.copy(message = "Saving")
    override def program: Program[Id, Int, Int] =
      Program(
        init = (0, Cmd.none),
        update = (msg, model) => (msg + model, Cmd.none),
        view = view,
        subscriptions = _ => Sub.none,
      )

    private def mouse(model: Int): Element[Int] =
      div
        .overflowScroll
        .cursor(CursorStyle.PointingHand)
        .opacity(Opacity(0.5f))
        .hover(Style.empty.cursorPointer)
        .active(Style.empty.opacity(Opacity(1f)))
        .onMouseDown(MouseButton.Left, model)
        .onMouseDownWith((down: MouseDownEvent) => Some(down.count.value))
        .onMouseUpWith((up: MouseUpEvent) => Some(up.count.value))
        .onMouseMove((move: MouseMoveEvent) => move.modifiers.size)
        .onHover {
          case HoverEvent.Entered => 1
          case HoverEvent.Left => 0
        }
        .onScroll { (scroll: ScrollEvent) =>
          scroll.delta match {
            case ScrollDelta.InPixels(_, _) => 1
            case ScrollDelta.InLines(_, _) => 2
          }
        }

    private def view(model: Int): Element[Int] = {
      val style: Style   = Style.empty.bg(Color.rgb(0x2e7d32)).p(1.rems)
      val width: Pixels  = 100.px
      val gap: Rems      = 2.rems
      val part: Fraction = Fraction(0.5f)
      div
        .withStyle(style)
        .flex
        .gap(gap)
        .w(width)
        .h(part)
        .px(8.px)(
          text(model.toString),
          button("+").onClickWith((_: ClickEvent) => Some(1)),
          memo(model)(count => text(count.toString)).key(Key("count")),
          mouse(model),
        )
    }
  }

  def testApp: Result = {
    val (model, _) = App.program.init
    App.program.view(model) match {
      case Element.Div(_, _, children) => children.length ==== 4
      case Element.Text(_) | Element.Mapped(_, _) | Element.Keyed(_, _) | Element.Memo(_, _, _, _) => Result.failure
    }
  }

  def testTitled: Result = App.window ==== WindowOptions("app", 900.px, 750.px)

  def testClose: Result = {
    val save = Cmd.attempt[Id, Int, Int](1)(_.getOrElse(0)).askBeforeClose
    Result.all(
      List(
        save.actions.length ==== 1L,
        Cmd.quitNow[Id, Int].actions.length ==== 1L,
        App.closeQuestion.message ==== "Saving",
        App.closeQuestion.waitLabel ==== CloseQuestion.default.waitLabel,
      )
    )
  }

  def testPackages: Result =
    Result.assert(!scala.compiletime.testing.typeChecks("core.Display.Flex")).log("`core` is visible")

}
