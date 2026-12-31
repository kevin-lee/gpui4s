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

  /** A person changed the text of a text field, also with text of the Input Method Editor (IME) that is not finished.
    * `text` is the whole text. A text field always sends it.
    */
  case TextChanged(node: NodeId, revision: TextRevision, text: String)

  /** A virtual list needs these rows for the frame that the backend draws now. It comes through
    * `Backend.Callbacks.onRequest`, and the runtime answers with a batch before it returns.
    *
    * @param keep the other children that must stay, because a person used them
    */
  case RowsNeeded(node: NodeId, first: RowIndex, count: RowCount, keep: List[NodeId])

  /** A person dropped the node `source` on the node `target`, which accepts it. `bounds` is the place of `target`. */
  case Dropped(target: NodeId, source: NodeId, position: Position, bounds: Bounds, modifiers: Set[ModifierKey])

  /** A person dropped files from another app on the node `target`, which accepts them. `bounds` is the place of
    * `target`.
    */
  case FilesDropped(
    target: NodeId,
    files: List[PickedFile],
    position: Position,
    bounds: Bounds,
    modifiers: Set[ModifierKey],
  )

  /** A canvas has this size in the frame that the backend draws now, and it needs a drawing for it. The runtime answers as
    * for `RowsNeeded`.
    */
  case CanvasResized(node: NodeId, width: Pixels, height: Pixels)

  /** A person pressed the keys of an action, and this node handles it. */
  case ActionCalled(node: NodeId, action: Action)

  /** A person pressed Escape or a mouse button outside this popup. */
  case Dismissed(node: NodeId)
  case WindowOpened(id: WindowId)
  case WindowClosed(id: WindowId)

  /** A person wants to close a window with the role `Extra`. It stays open until `CloseWindow`. */
  case WindowCloseRequested(id: WindowId)

  /** A window with the role `Extra` did not open. `message` is the text of GPUI. */
  case WindowNotOpened(id: WindowId, message: String)

  /** The start of the app failed. It answers no command, and the app has nothing to show. */
  case StartFailed(failure: StartFailure)

  /** A person selected "wait" in the question before a close. */
  case CloseDelayed

  /** The shim cannot show an image, for example because its bytes are broken or its address does not answer. It comes one
    * time for each image.
    */
  case ImageFailed(id: ImageId, message: String)

  /** The answer to `ReadClipboard`. `None` means that the clipboard has no text. */
  case ClipboardRead(request: RequestId, result: Either[ClipboardError, Option[String]])

  /** The answer to `ChoosePaths` for folders and to `ChooseSavePath`. `None` means that the person cancelled the dialog. */
  case PathsChosen(request: RequestId, result: Either[FileDialogError, Option[List[FilePath]]])

  /** The answer to `ChoosePaths` for files. `None` means that the person cancelled the dialog. */
  case FilesChosen(request: RequestId, result: Either[FileDialogError, Option[List[PickedFile]]])
}
