package effects

import cats.syntax.all.*
import gpui4s.ui.*

/** Loads a text with slow work, which can fail. The model, the messages and the functions do not know the effect type.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object Effects {

  enum Status {
    case Empty
    case Loading
    case Loaded(text: String)
    case Failed(reason: String)
  }

  /** @param clicks a counter that shows that the window reacts while the work runs */
  final case class Model(status: Status, clicks: Int)

  enum Msg {
    case Load(work: Work)
    case Done(result: Either[Throwable, String])
    case Click
  }

  /** What the slow work does at its end. */
  enum Work {
    case Succeeds
    case Fails
  }

  val initial: Model = Model(Status.Empty, 0)

  /** @param load runs the slow work. It must not run on the User Interface (UI) thread */
  def update[F[*]](load: Work => F[String])(msg: Msg, model: Model): (Model, Cmd[F, Msg]) = msg match {
    case Msg.Load(work) =>
      model.status match {
        case Status.Loading => (model, Cmd.none)
        case Status.Empty | Status.Loaded(_) | Status.Failed(_) =>
          (model.copy(status = Status.Loading), Cmd.attempt(load(work))(Msg.Done(_)))
      }
    case Msg.Done(Right(text)) => (model.copy(status = Status.Loaded(text)), Cmd.none)
    case Msg.Done(Left(cause)) => (model.copy(status = Status.Failed(cause.getMessage)), Cmd.none)
    case Msg.Click => (model.copy(clicks = model.clicks + 1), Cmd.none)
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
        text(statusText(model.status)),
        div
          .flex
          .gap(8.px)(
            button("Load").withStyle(buttonStyle).onClick(Msg.Load(Work.Succeeds)),
            button("Load and fail").withStyle(buttonStyle).onClick(Msg.Load(Work.Fails)),
            button("Click").withStyle(buttonStyle).onClick(Msg.Click),
          ),
        text(s"Clicks: ${model.clicks.show}"),
      )

  private def statusText(status: Status): String = status match {
    case Status.Empty => "Nothing loaded"
    case Status.Loading => "Loading"
    case Status.Loaded(text) => s"Loaded: $text"
    case Status.Failed(reason) => s"Failed: $reason"
  }

  private val buttonStyle: Style =
    Style.empty.px(24.px).py(8.px).bg(Color.rgb(0x2e7d32)).textColor(Color.rgb(0xffffff)).rounded(6.px)

}
