package gpui4s.runtime

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.Cmd
import refined4s.*

/** One effect with `askBeforeClose` that the runtime started. */
private[gpui4s] type WorkId = WorkId.Type
private[gpui4s] object WorkId extends Newtype[Long] {
  given workIdEq: Eq[WorkId]     = deriving[Eq]
  given workIdShow: Show[WorkId] = deriving[Show]
}

/** The effects with `askBeforeClose`, and what must happen when none of them is left.
  *
  * Only the User Interface (UI) thread changes it. An effect gets its ID when it starts, and it loses the ID in the pass
  * that handles its result. So a result that waits in the queue still counts, and a second call of `onDone` changes
  * nothing.
  *
  * @param question if the backend has the close question now
  * @param mode     if the app closes by itself after the last effect
  * @param quit     if `Cmd.quit` waits until the runtime knows whether an effect is left
  * @author Kevin Lee
  * @since 2026-12-29
  */
final private[gpui4s] case class MarkedWork(
  nextId: Long,
  running: Set[WorkId],
  question: MarkedWork.Question,
  mode: MarkedWork.Mode,
  quit: MarkedWork.Quit,
) derives Eq,
      Show
private[gpui4s] object MarkedWork {

  enum Question derives Eq, Show {
    case NotSet
    case IsSet
  }

  enum Mode derives Eq, Show {
    case StaysOpen

    /** A person selected "wait". */
    case ClosesWhenDone
  }

  enum Quit derives Eq, Show {
    case NotRequested
    case Requested
  }

  val empty: MarkedWork = MarkedWork(1L, Set.empty, Question.NotSet, Mode.StaysOpen, Quit.NotRequested)

  extension (work: MarkedWork) {

    def isRunning: Boolean = work.running.nonEmpty

    /** Gives an ID to each marked effect of a command, before one of them starts. So `Cmd.quit` sees all of them. */
    def register[F[*], Msg](cmd: Cmd[F, Msg]): (MarkedWork, List[(Cmd.Action[F, Msg], Option[WorkId])]) =
      cmd.actions.toList.mapAccumulate(work) { (work, action) =>
        action match {
          case Cmd.Action.Effect(_, Cmd.OnClose.Ask) | Cmd.Action.Attempt(_, _, Cmd.OnClose.Ask) |
               Cmd.Action.WriteFile(_, _, _, Cmd.OnClose.Ask) =>
            val id = WorkId(work.nextId)
            (work.copy(nextId = work.nextId + 1L, running = work.running + id), (action, id.some))
          case Cmd.Action.Effect(_, Cmd.OnClose.Ignore) | Cmd.Action.Attempt(_, _, Cmd.OnClose.Ignore) |
               Cmd.Action.Focus(_) | Cmd.Action.BringToFront(_) | Cmd.Action.ReadClipboard(_) |
               Cmd.Action.WriteClipboard(_) | Cmd.Action.OpenFiles(_, _) | Cmd.Action.OpenFolders(_, _) |
               Cmd.Action.ChooseSavePath(_, _) | Cmd.Action.ReadFile(_, _, _) |
               Cmd.Action.WriteFile(_, _, _, Cmd.OnClose.Ignore) |
               // The dialog for the place is no work. `WriteFile` is.
               Cmd.Action.SaveFile(_, _, _, _) | Cmd.Action.Quit() | Cmd.Action.QuitNow() =>
            (work, (action, none))
        }
      }

    def done(id: WorkId): MarkedWork = work.copy(running = work.running - id)
  }
}
