package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}
import gpui4s.core.*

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
  case MouseDown(
    node: NodeId,
    button: MouseButton,
    position: Position,
    modifiers: Set[ModifierKey],
    count: ClickCount,
  )
  case MouseUp(
    node: NodeId,
    button: MouseButton,
    position: Position,
    modifiers: Set[ModifierKey],
    count: ClickCount,
  )
  case MouseMove(node: NodeId, position: Position, pressed: Option[MouseButton], modifiers: Set[ModifierKey])
  case Hover(node: NodeId, event: HoverEvent)
  case Scroll(node: NodeId, position: Position, delta: ScrollDelta, modifiers: Set[ModifierKey])
  case KeyDown(node: NodeId, keystroke: Keystroke, press: KeyPress)
  case KeyUp(node: NodeId, keystroke: Keystroke)

  /** The node has the focus of the keyboard now. */
  case Focus(node: NodeId)

  /** The node had the focus of the keyboard before. */
  case Blur(node: NodeId)
  case WindowOpened(id: WindowId)
  case WindowClosed(id: WindowId)

  /** The start of the app failed. It answers no command, and the app has nothing to show. */
  case StartFailed(failure: StartFailure)

  /** A person selected "wait" in the question before a close. */
  case CloseDelayed

  /** The shim cannot show an image, for example because its bytes are broken or its address does not answer. It comes one
    * time for each image.
    */
  case ImageFailed(id: ImageId, message: String)
}
