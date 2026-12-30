package gpui4s.web.test

import cats.syntax.all.*
import gpui4s.core.{ArcDirection, ArcSize}
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import scala.concurrent.Future

/** An app with a text field, a popup, a menu, a tooltip, 2 moving boxes, a canvas and boxes for drag and drop. Each part
  * has its own colors, so a test can find it in a screenshot. The app writes each message to the page.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object LayerTestApp extends Gpui4sApp[Future, LayerTestApp.Model, LayerTestApp.Msg] {

  /** @param isRight if the box with the transition is at the right side
    * @param isWide  if the canvas has its large width
    */
  final case class Model(text: String, isPopupOpen: Boolean, isMenuOpen: Boolean, isRight: Boolean, isWide: Boolean)

  enum Msg {
    case Typed(text: String)
    case TogglePopup
    case ClosePopup
    case ToggleMenu
    case CloseMenu
    case Pick(item: String)
    case MoveBox
    case ResizeCanvas
    case Dropped(value: String, x: Int, y: Int)
  }

  private val BoxDrag: DragType[String]   = DragType("box")
  private val OtherDrag: DragType[String] = DragType("other")

  override def window: WindowOptions = WindowOptions.titled("Layer test")

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  override def program: Program[Future, Model, Msg] =
    Program(
      init = (Model("", isPopupOpen = false, isMenuOpen = false, isRight = false, isWide = false), Cmd.none),
      update = (msg, model) => {
        TestPage.addEvent(line(msg))
        (next(msg, model), Cmd.none)
      },
      view = view,
      subscriptions = _ => Sub.none,
    )

  private def line(msg: Msg): String = msg match {
    case Msg.Typed(text) => s"text $text"
    case Msg.TogglePopup => "toggle popup"
    case Msg.ClosePopup => "close popup"
    case Msg.ToggleMenu => "toggle menu"
    case Msg.CloseMenu => "close menu"
    case Msg.Pick(item) => s"pick $item"
    case Msg.MoveBox => "move box"
    case Msg.ResizeCanvas => "resize canvas"
    case Msg.Dropped(value, x, y) => s"drop $value at ${x.show},${y.show}"
  }

  private def next(msg: Msg, model: Model): Model = msg match {
    case Msg.Typed(text) => model.copy(text = text)
    case Msg.TogglePopup => model.copy(isPopupOpen = !model.isPopupOpen)
    case Msg.ClosePopup => model.copy(isPopupOpen = false)
    case Msg.ToggleMenu => model.copy(isMenuOpen = !model.isMenuOpen)
    case Msg.CloseMenu | Msg.Pick(_) => model.copy(isMenuOpen = false)
    case Msg.MoveBox => model.copy(isRight = !model.isRight)
    case Msg.ResizeCanvas => model.copy(isWide = !model.isWide)
    case Msg.Dropped(_, _, _) => model
  }

  /** Each row has 60 pixels, so a test knows where each part is. */
  private def row: Element.Div[Nothing] = div.flex.h(60.px)

  private def box(label: String): Element.Div[Nothing] =
    button(label).w(120.px).h(40.px).bg(Color.rgb(0xe0e0e0)).focusVisible(Style.empty.bg(Color.rgb(0x9e9e9e)))

  private def view(model: Model): Element[Msg] =
    div
      .flex
      .flexCol
      .size(Fraction(1f))
      .bg(Color.rgb(0xf5f5f5))
      .textColor(Color.rgb(0x212121))
      .textSize(16.px)(
        row(fieldWithPopup(model), box("Popup").onClick(Msg.TogglePopup)),
        row(menuButton(model), box("Tip")(tooltip.bg(Color.rgb(0xffab00)).p(8.px)(text("A tooltip")))),
        row(
          box("Move").onClick(Msg.MoveBox),
          // The width moves the box after it.
          div.w(if (model.isRight) 400.px else 0.px).h(40.px).transition(600.ms, Easing.Linear),
          div.w(40.px).h(40.px).bg(Color.rgb(0xd50000)),
        ),
        row(
          div
            .h(40.px)
            .bg(Color.rgb(0x00c853))
            .animateRepeated(Style.empty.w(40.px), Style.empty.w(300.px), 500.ms, Easing.Linear, Repeat.Alternate)
        ),
        div
          .flex
          .h(140.px)(
            box("Resize").onClick(Msg.ResizeCanvas),
            canvas(size => shapes(size.width))
              .w(if (model.isWide) 300.px else 200.px)
              .h(120.px)
              .bg(Color.rgb(0xffffff)),
          ),
        row(
          box("Drag").bg(Color.rgb(0xaa00ff)).draggable(BoxDrag, "값"),
          box("Other").bg(Color.rgb(0x795548)).draggable(OtherDrag, "other"),
          div.w(80.px),
          div
            .w(200.px)
            .h(40.px)
            .bg(Color.rgb(0x00b8d4))
            .dragOver(Style.empty.bg(Color.rgb(0xff6d00)))
            .onDropWith(BoxDrag)((value, event) =>
              Msg.Dropped(value, event.position.x.value.toInt, event.target.origin.x.value.toInt).some
            ),
        ),
      )

  private def fieldWithPopup(model: Model): Element[Msg] = {
    val field = textField(model.text).w(200.px).h(40.px).bg(Color.rgb(0xffffff)).onTextChanged(Msg.Typed(_))
    // Like the suggestions below a search field. The field keeps the focus.
    if (model.isPopupOpen)
      div(
        field,
        popup(Placement.below)
          .onDismiss(Msg.ClosePopup)
          .w(200.px)
          .h(100.px)
          .bg(Color.rgb(0xffea00))(text(s"Search for ${model.text}")),
      )
    else div(field)
  }

  private def menuButton(model: Model): Element[Msg] = {
    val more = box("Menu").tabIndex(0).onClick(Msg.ToggleMenu)
    if (model.isMenuOpen)
      more(
        menu(Placement.below)
          .onDismiss(Msg.CloseMenu)
          .w(160.px)
          .bg(Color.rgb(0xc51162))(
            List("First", "Second").map { name =>
              menuItem(name).h(30.px).focus(Style.empty.bg(Color.rgb(0x64dd17))).onClick(Msg.Pick(name))
            }*
          )
      )
    else more
  }

  /** A blue rectangle at the right edge, a red triangle, a green half of a circle and a thick brown line. */
  private def shapes(width: Float): List[Paint] = List(
    Paint.rect(width - 30f, 0f, 30f, 20f).bg(Color.rgb(0x2962ff)),
    Paint.fill(Path.from(10f, 10f).lineTo(50f, 10f).lineTo(10f, 50f).close, Color.rgb(0xd50000)),
    Paint.fill(
      Path.from(60f, 50f).arcTo(120f, 50f, 30f, ArcSize.Small, ArcDirection.Clockwise).close,
      Color.rgb(0x00c853),
    ),
    Paint.stroke(Path.line(10f, 80f, 130f, 80f), 10f, Color.rgb(0x795548)),
    Paint.text(s"width ${width.toInt.show}", 10f, 92f),
    // The same text 3 times, at the left edge, in the middle and at the right edge of the place 160.
    Paint.text("HH", 160f, 20f).textColor(Color.rgb(0xff00ff)),
    Paint.text("HH", 160f, 44f).textColor(Color.rgb(0xff00ff)).center,
    Paint.text("HH", 160f, 68f).textColor(Color.rgb(0xff00ff)).end,
  )

}
