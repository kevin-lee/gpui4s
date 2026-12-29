package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}

/** The name of an element for `Cmd.focus`. An element gets it with `trackFocus`, as in GPUI.
  *
  * Each handle is for one element in the window. When 2 elements have the same one, `Cmd.focus` uses the first one,
  * from the root down.
  *
  * {{{
  * val add = FocusHandle(Key("add"))
  * button("Add").trackFocus(add)
  * row(task).trackFocus(FocusHandle.of(task.id))
  * }}}
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
final case class FocusHandle(key: Key) derives Eq, Show
object FocusHandle {
  def of[K](key: K)(using toKey: ToKey[K]): FocusHandle = FocusHandle(toKey.toKey(key))
}

/** If an element can have the focus of the keyboard. */
enum Focusability derives Eq, Show {
  case NotFocusable

  /** A click and `Cmd.focus` can give the focus to the element, and the Tab key does not. */
  case Focusable

  /** The Tab key can give the focus to the element too. An element with a smaller index comes first, and elements with
    * the same index have the order of the tree.
    */
  case TabStop(index: Int)
}

/** What an element says about the focus. */
final case class FocusOptions(focusability: Focusability, handle: Option[FocusHandle]) derives Eq, Show
object FocusOptions {
  val none: FocusOptions = FocusOptions(Focusability.NotFocusable, None)

  extension (options: FocusOptions) {

    /** It keeps the place in the tab order. */
    def focusable: FocusOptions = options.focusability match {
      case Focusability.NotFocusable => options.copy(focusability = Focusability.Focusable)
      case Focusability.Focusable | Focusability.TabStop(_) => options
    }

    def tabStop(index: Int): FocusOptions = options.copy(focusability = Focusability.TabStop(index))

    def tracked(handle: FocusHandle): FocusOptions = options.focusable.copy(handle = handle.some)
  }
}
