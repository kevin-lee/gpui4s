package effects

import cats.syntax.all.*
import gpui4s.ui.*

/** Loads a text with slow work, which can fail, and saves with work that a close must not lose. The model, the messages and the functions do not know the effect type.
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

  enum Save {
    case NotSaved
    case Saving
    case Saved
    case Failed(reason: String)
  }

  /** @param clicks a counter that shows that the window reacts while the work runs */
  final case class Model(status: Status, save: Save, clicks: Int)

  enum Msg {
    case Load(work: Work)
    case Done(result: Either[Throwable, String])
    case Save(work: Work)
    case SaveDone(result: Either[Throwable, Unit])
    case Click
    case Quit
  }

  /** What the slow work does at its end. */
  enum Work {
    case Succeeds
    case Fails
  }

  val initial: Model = Model(Status.Empty, Save.NotSaved, 0)

  /** The functions run slow work, so they must not use the User Interface (UI) thread.
    *
    * @param load nobody needs its text after the app closed, so it does not stop a close
    * @param save a close asks the person first while it runs
    */
  def update[F[*]](load: Work => F[String], save: Work => F[Unit])(msg: Msg, model: Model): (Model, Cmd[F, Msg]) =
    msg match {
      case Msg.Load(work) =>
        model.status match {
          case Status.Loading => (model, Cmd.none)
          case Status.Empty | Status.Loaded(_) | Status.Failed(_) =>
            (model.copy(status = Status.Loading), Cmd.attempt(load(work))(Msg.Done(_)))
        }
      case Msg.Done(Right(text)) => (model.copy(status = Status.Loaded(text)), Cmd.none)
      case Msg.Done(Left(cause)) => (model.copy(status = Status.Failed(cause.getMessage)), Cmd.none)
      case Msg.Save(work) =>
        model.save match {
          case Save.Saving => (model, Cmd.none)
          case Save.NotSaved | Save.Saved | Save.Failed(_) =>
            (model.copy(save = Save.Saving), Cmd.attempt(save(work))(Msg.SaveDone(_)).askBeforeClose)
        }
      case Msg.SaveDone(Right(())) => (model.copy(save = Save.Saved), Cmd.none)
      case Msg.SaveDone(Left(cause)) => (model.copy(save = Save.Failed(cause.getMessage)), Cmd.none)
      case Msg.Quit => (model, Cmd.quit)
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
        text(saveText(model.save)),
        div
          .flex
          .gap(8.px)(
            button("Save").withStyle(buttonStyle).onClick(Msg.Save(Work.Succeeds)),
            button("Save and fail").withStyle(buttonStyle).onClick(Msg.Save(Work.Fails)),
            button("Quit").withStyle(buttonStyle).onClick(Msg.Quit),
          ),
        text(s"Clicks: ${model.clicks.show}"),
      )

  private def statusText(status: Status): String = status match {
    case Status.Empty => "Nothing loaded"
    case Status.Loading => "Loading"
    case Status.Loaded(text) => s"Loaded: $text"
    case Status.Failed(reason) => s"Failed: $reason"
  }

  private def saveText(save: Save): String = save match {
    case Save.NotSaved => "Not saved"
    case Save.Saving => "Saving"
    case Save.Saved => "Saved"
    case Save.Failed(reason) => s"Not saved: $reason"
  }

  private val buttonStyle: Style =
    Style.empty.px(24.px).py(8.px).bg(Color.rgb(0x2e7d32)).textColor(Color.rgb(0xffffff)).rounded(6.px)

}
