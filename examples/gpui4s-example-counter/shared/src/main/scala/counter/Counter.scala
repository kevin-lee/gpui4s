package counter

import gpui4s.ui.*

/** The model, the messages and the pure functions of the counter.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object Counter {

  final case class Model(count: Int)

  enum Msg {
    case Increment
    case Decrement
  }

  def update[F[*]](msg: Msg, model: Model): (Model, Cmd[F, Msg]) = msg match {
    case Msg.Increment => (model.copy(count = model.count + 1), Cmd.none)
    case Msg.Decrement => (model.copy(count = model.count - 1), Cmd.none)
  }

  def view(model: Model): Element[Msg] =
    div
      .flex
      .flexCol
      .gap(16.px)
      .p(32.px)
      .bg(Color.rgb(0xf5f5f5))
      .textColor(Color.rgb(0x212121))
      .textSize(24.px)(
        text(s"Count: ${model.count.toString}"),
        div
          .flex
          .gap(8.px)(
            button("-").withStyle(buttonStyle).onClick(Msg.Decrement),
            button("+").withStyle(buttonStyle).onClick(Msg.Increment),
          ),
      )

  private val buttonStyle: Style =
    Style.empty.px(24.px).py(8.px).bg(Color.rgb(0x2e7d32)).textColor(Color.rgb(0xffffff)).rounded(6.px)

}
