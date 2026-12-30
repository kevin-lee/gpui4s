package gpui4s.web.test

import cats.syntax.all.*
import gpui4s.core.FlexFactor
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.Future

/** An app with a virtual list of 100000 rows that writes each change of a text to the page.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object ListTestApp extends Gpui4sApp[Future, Map[Int, String], ListTestApp.Msg] {

  enum Msg {
    case Typed(item: Int, text: String)
  }

  private val items: Vector[Int] = (0 until 100000).toVector

  private val rows: AtomicInteger = new AtomicInteger(0)

  /** The number of rows that Scala made. */
  def countRows: Int = rows.get

  override def window: WindowOptions = WindowOptions.titled("List test")

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  /** The model has the texts of the rows. */
  override def program: Program[Future, Map[Int, String], Msg] =
    Program(
      init = (Map.empty, Cmd.none),
      update = {
        case (Msg.Typed(item, text), model) =>
          TestPage.addEvent(s"text ${item.show} $text")
          (model.updated(item, text), Cmd.none)
      },
      view = model =>
        div
          .flex
          .flexCol
          .size(Fraction(1f))
          .bg(Color.rgb(0xffffff))(
            virtualList(items, 40.px)(identity)(row(model)).flexGrow(FlexFactor(1f)).w(400.px)
          ),
      subscriptions = _ => Sub.none,
    )

  /** The row 50003 is green, so the test finds its place in the pixels. */
  private def row(model: Map[Int, String])(item: Int): Element[Msg] = {
    val _     = rows.incrementAndGet()
    val color = if (item === 50003) 0x2e7d32 else 0xf5f5f5
    div(
      div(text(s"row ${item.show}")).w(120.px),
      textField(model.getOrElse(item, "")).w(150.px).onTextChanged(Msg.Typed(item, _)),
    ).flex.itemsCenter.h(40.px).bg(Color.rgb(color))
  }

}
