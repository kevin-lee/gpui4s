package gpui4s.testkit

import cats.Id
import gpui4s.core.*

/** The counter of section 5.3 of the design. */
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
      .gap(8.px)(
        text(s"Count: ${model.count}"),
        button("+").onClick(Msg.Increment),
        button("-").onClick(Msg.Decrement),
      )

  val program: Program[Id, Model, Msg] =
    Program(
      init = (Model(0), Cmd.none),
      update = update,
      view = view,
      subscriptions = _ => Sub.none,
    )

}
