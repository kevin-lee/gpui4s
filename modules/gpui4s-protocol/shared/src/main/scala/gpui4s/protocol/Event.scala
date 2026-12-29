package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}
import gpui4s.core.{ClickCount, ClickSource, ModifierKey, Position}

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

  /** A person selected "wait" in the question before a close. */
  case CloseDelayed
}
