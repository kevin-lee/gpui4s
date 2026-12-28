package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}
import refined4s.modules.cats.derivation.*
import refined4s.types.all.*

/** What made a click. */
enum ClickSource derives Eq, Show {
  case Mouse
  case Keyboard
  case Touch
}

/** A key that changes the meaning of a click. */
enum ModifierKey derives Eq, Show {
  case Control
  case Alt
  case Shift

  /** The Command key on macOS, the Windows key on Windows and the Super key on Linux. */
  case Platform
  case Function
}

/** The number of clicks that follow each other. A double click has 2. */
type ClickCount = ClickCount.Type
object ClickCount extends InlinedNumericMin[Int], CatsEqShow[Int] {
  override inline def minValue: Int = 0
}

/** A point in a window, from the top left corner of the window content. */
final case class Position(x: Pixels, y: Pixels) derives Eq, Show

/** What a click handler gets.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class ClickEvent(
  source: ClickSource,
  position: Position,
  modifiers: Set[ModifierKey],
  count: ClickCount,
) derives Eq,
      Show
