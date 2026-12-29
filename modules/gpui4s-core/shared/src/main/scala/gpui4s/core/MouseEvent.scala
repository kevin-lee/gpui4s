package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** A button of the mouse.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum MouseButton derives Eq, Show {
  case Left
  case Right
  case Middle
  case NavigateBack
  case NavigateForward
}

/** A mouse button went down over an element. */
final case class MouseDownEvent(
  button: MouseButton,
  position: Position,
  modifiers: Set[ModifierKey],
  count: ClickCount,
) derives Eq,
      Show

/** A mouse button went up over an element. The press can have started somewhere else. */
final case class MouseUpEvent(
  button: MouseButton,
  position: Position,
  modifiers: Set[ModifierKey],
  count: ClickCount,
) derives Eq,
      Show

/** The mouse moved over an element.
  *
  * @param pressedButton the button that is down
  */
final case class MouseMoveEvent(
  position: Position,
  pressedButton: Option[MouseButton],
  modifiers: Set[ModifierKey],
) derives Eq,
      Show

/** What the mouse did with an element that listens to it. */
enum HoverEvent derives Eq, Show {
  case Entered
  case Left
}

/** How far a person scrolled. A negative `y` shows what is below. */
enum ScrollDelta derives Eq, Show {

  /** For example from a trackpad. */
  case InPixels(x: Pixels, y: Pixels)

  /** For example from a mouse wheel. */
  case InLines(x: Lines, y: Lines)
}

/** A person scrolled with the mouse over an element. The element does not have to scroll its content. */
final case class ScrollEvent(
  position: Position,
  delta: ScrollDelta,
  modifiers: Set[ModifierKey],
) derives Eq,
      Show
