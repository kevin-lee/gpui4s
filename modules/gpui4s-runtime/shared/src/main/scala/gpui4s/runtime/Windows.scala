package gpui4s.runtime

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.{AppWindow, Key}
import gpui4s.protocol.{Command, WindowId}

/** The extra windows of an app. The main one is not here, because it is there from the start to the end.
  *
  * @param nextId     the ID of the next window. An ID is never used again
  * @param entries    the windows in the last list of the app
  * @param duplicates the keys that 2 windows of that list have. The app knows about them
  * @author Kevin Lee
  * @since 2027-01-01
  */
final private[gpui4s] case class Windows[Msg](
  nextId: Long,
  entries: List[Windows.Entry[Msg]],
  duplicates: Set[Key],
)
private[gpui4s] object Windows {

  enum Status derives Eq, Show {

    /** The backend has the window, or opens it now. */
    case Shown

    /** The window did not open, or went away by itself, and the app still gives it. It does not open again until the app
      * takes its key out of the list. Else a window that cannot open would give an error for each message.
      */
    case Gone
  }

  final case class Entry[Msg](key: Key, id: WindowId, title: String, onClose: Msg, status: Status)

  /** What the list of an app changes.
    *
    * @param views  the content of each window that must be open
    * @param titles the commands for the titles that changed
    */
  final case class Plan[Msg](
    windows: Windows[Msg],
    views: List[RenderedTree.WindowView[Msg]],
    titles: List[Command],
    errors: List[RuntimeError],
  )

  def empty[Msg]: Windows[Msg] = Windows(Loop.MainWindow.value + 1L, List.empty, Set.empty)

  extension [Msg](windows: Windows[Msg]) {

    def isEmpty: Boolean = windows.entries.isEmpty

    def ofKey(key: Key): Option[Entry[Msg]] = windows.entries.find(_.key === key)

    def ofId(id: WindowId): Option[Entry[Msg]] = windows.entries.find(_.id === id)

    /** The runtime opened a window with this ID at some time. An event can come after the runtime closed it. */
    def isKnown(id: WindowId): Boolean = id.value > Loop.MainWindow.value && id.value < windows.nextId

    def gone(id: WindowId): Windows[Msg] =
      windows.copy(entries =
        windows.entries.map(entry => if (entry.id === id) entry.copy(status = Status.Gone) else entry)
      )

    /** Compares the list of the app with the windows that are open. */
    def plan(wanted: List[AppWindow[Msg]]): Plan[Msg] = {
      val (seen, firsts)    = wanted.mapAccumulate(Set.empty[Key]) { (seen, window) =>
        (seen + window.key, Option.when(!seen.contains(window.key))(window))
      }
      val unique            = firsts.flatten
      val duplicates        =
        if (unique.length === wanted.length) Set.empty[Key]
        else seen.filter(key => wanted.count(_.key === key) > 1)
      val (nextId, planned) = unique.mapAccumulate(windows.nextId) { (nextId, window) =>
        windows.ofKey(window.key) match {
          case Some(entry) =>
            (nextId, (entry.copy(title = window.options.title, onClose = window.onClose), entry.title, window))
          case None =>
            val title = window.options.title
            (nextId + 1L, (Entry(window.key, WindowId(nextId), title, window.onClose, Status.Shown), title, window))
        }
      }
      val shown             = planned.filter { case (entry, _, _) => entry.status === Status.Shown }
      Plan(
        Windows(nextId, planned.map { case (entry, _, _) => entry }, duplicates),
        shown.map { case (entry, _, window) => RenderedTree.WindowView(entry.id, window.options, window.view) },
        shown.collect {
          case (entry, oldTitle, _) if entry.title =!= oldTitle => Command.SetWindowTitle(entry.id, entry.title)
        },
        duplicates.diff(windows.duplicates).toList.map(RuntimeError.DuplicateWindow(_)),
      )
    }
  }

}
