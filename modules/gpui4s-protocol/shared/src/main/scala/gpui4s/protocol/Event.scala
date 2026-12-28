package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}
import gpui4s.core.Pixels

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

/** A point in a window, from the top left corner of the window content. */
final case class Position(x: Pixels, y: Pixels) derives Eq, Show

/** Why the app has nothing to show after its start. `message` is the text of GPUI. */
enum StartFailure derives Eq, Show {
  case WindowNotOpened(id: WindowId, message: String)
  case FontNotLoaded(message: String)
}

/** A message from the Rust shim to Scala.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum Event derives Eq, Show {
  case Click(
    node: NodeId,
    source: ClickSource,
    position: Position,
    modifiers: Set[ModifierKey],
    count: ClickCount,
  )
  case WindowOpened(id: WindowId)
  case WindowClosed(id: WindowId)

  /** The start of the app failed. It answers no command, and the app has nothing to show. */
  case StartFailed(failure: StartFailure)
}
