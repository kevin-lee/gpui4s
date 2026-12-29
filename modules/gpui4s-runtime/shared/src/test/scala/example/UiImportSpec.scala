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

    private val field: FocusHandle = FocusHandle(Key("field"))

    def focusField: Cmd[Id, Int] = Cmd.focus(field)

    private def keyboard(model: Int): Element[Int] =
      div
        .trackFocus(field)
        .tabIndex(0)
        .focus(Style.empty.opacity(Opacity(1f)))
        .focusVisible(Style.empty.opacity(Opacity(0.9f)))
        .inFocus(Style.empty.opacity(Opacity(0.8f)))
        .onFocus(1)
        .onBlur(0)
        .onKeyDownWith { (down: KeyDownEvent) =>
          (down.keystroke, down.press) match {
            case (Keystroke(KeyName.Up, _, modifiers), KeyPress.New) if modifiers.contains(ModifierKey.Alt) => Some(1)
            case (_, KeyPress.New | KeyPress.Held) => None
          }
        }
        .onKeyUpWith((up: KeyUpEvent) => up.keystroke.char.map(_.length))
        .onKeyUp(KeyName.Enter, model)

    private val icon: ImageBytes = ImageBytes.ofText("<svg/>")

    private def images: Element[Int] =
      div(
        img(ImageSource.bytes(ImageFormat.Png, ImageBytes(Array.empty[Byte]))).objectFit(ObjectFit.Cover).grayscale,
        img(ImageSource.uri("https://example.com/a.png")).w(20.px).onClick(1),
        svg(icon).size(16.px).textColor(Color.rgb(0x2e7d32)).hover(Style.empty.opacity(Opacity(0.5f))),
      )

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
          keyboard(model),
          images,
        )
    }
  }

  def testApp: Result = {
    val (model, _) = App.program.init
    App.program.view(model) match {
      case Element.Div(_, _, _, children) => children.length ==== 6
      case Element.Text(_) | Element.Mapped(_, _) | Element.Keyed(_, _) | Element.Memo(_, _, _, _) |
           Element.Img(_, _, _, _, _) | Element.Svg(_, _, _, _) =>
        Result.failure
    }
  }

  def testTitled: Result = App.window ==== WindowOptions("app", 900.px, 750.px)

  def testClose: Result = {
    val save = Cmd.attempt[Id, Int, Int](1)(_.getOrElse(0)).askBeforeClose
    Result.all(
      List(
        save.actions.length ==== 1L,
        Cmd.quitNow[Id, Int].actions.length ==== 1L,
        App.focusField.actions.length ==== 1L,
        App.closeQuestion.message ==== "Saving",
        App.closeQuestion.waitLabel ==== CloseQuestion.default.waitLabel,
      )
    )
  }

  def testPackages: Result =
    Result.assert(!scala.compiletime.testing.typeChecks("core.Display.Flex")).log("`core` is visible")

}
