package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}
import gpui4s.core.{
  AbsoluteLength,
  Action,
  CloseQuestion,
  Focusability,
  ImageSource,
  ImageStyle,
  KeyBinding,
  Layer,
  Menu,
  OpenOptions,
  Paint,
  SaveOptions,
  Transition,
  WindowOptions
}

/** What a node of the retained tree is. */
enum NodeKind derives Eq, Show {
  case Div
  case Text

  /** An image with its own colors. */
  case Img

  /** The shape of an SVG image in the text color. */
  case Svg

  /** A field with one line of text that a person can change. */
  case TextField

  /** A container that scrolls and has only the rows near its view. */
  case VirtualList

  /** It shows the drawing that Scala makes for its size. */
  case Canvas
}

/** Why Scala gives a text to a text field. */
enum TextUpdate derives Eq, Show {

  /** The answer to a change of a person. The person can still undo the earlier changes. */
  case Correct

  /** A new text, for example an empty one after the app used the old one. The person cannot undo it, because the old text
    * can belong to something else.
    */
  case Replace
}

/** What the close button of a window does. */
enum WindowRole derives Eq, Show {

  /** It closes the window, after the question before a close when one is set. */
  case Main

  /** It sends `WindowCloseRequested`, and the window stays open until `CloseWindow`. */
  case Extra
}

/** What a person can select in a dialog. */
enum PathKind derives Eq, Show {
  case Files
  case Folders
}

/** The kind of event that a node can listen to. */
enum EventKind derives Eq, Show {
  case Click
  case MouseDown
  case MouseUp
  case MouseMove

  /** The mouse enters the node or leaves it. */
  case Hover
  case Scroll
  case KeyDown
  case KeyUp

  /** The node gets the focus of the keyboard. */
  case Focus

  /** The node loses the focus of the keyboard. */
  case Blur

  /** A person pressed Escape or a mouse button outside a popup. */
  case Dismiss
}

/** A message from Scala to the Rust shim.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum Command derives Eq, Show {
  case CreateNode(id: NodeId, kind: NodeKind)
  case RemoveNode(id: NodeId)
  case InsertChild(parent: NodeId, index: ChildIndex, child: NodeId)
  case MoveChild(parent: NodeId, from: ChildIndex, to: ChildIndex)
  case RemoveChild(parent: NodeId, child: NodeId)
  case SetText(id: NodeId, text: String)

  /** Sets the given properties and keeps the other properties of the node. */
  case SetStyle(id: NodeId, state: StyleState, properties: List[StyleProperty])

  /** Gives the named properties their default value again. */
  case ClearStyle(id: NodeId, state: StyleState, properties: List[StylePropertyName])

  /** Replaces the kinds of events that the node listens to. */
  case SetListeners(id: NodeId, events: Set[EventKind])
  case SetFocusability(id: NodeId, focusability: Focusability)

  /** Gives the focus of the keyboard to a node that can have it. */
  case FocusNode(id: NodeId)

  /** The node shows this image now. It needs an image that `AddImage` gave before. */
  case SetImage(id: NodeId, image: ImageId)
  case SetImageStyle(id: NodeId, style: ImageStyle)

  /** The text that a text field must show. The shim ignores it when a person changed the field after `revision`, because
    * Scala then answers the newer change too.
    */
  case SetFieldText(id: NodeId, revision: TextRevision, update: TextUpdate, text: String)

  /** The text that an empty text field shows. */
  case SetPlaceholder(id: NodeId, text: String)

  /** Says which row each child of a virtual list is. A change of the children takes this away, so it comes after them.
    *
    * @param count   the number of rows of the whole list
    * @param indexes one index for each child, from the smallest to the largest
    */
  case SetRows(id: NodeId, count: RowCount, height: AbsoluteLength, indexes: List[RowIndex])

  /** Replaces the names of the actions that the node handles. */
  case SetActions(id: NodeId, actions: List[Action])

  /** Says how a `Div` shows. A popup needs a parent, because it shows next to it. */
  case SetLayer(id: NodeId, layer: Layer)

  /** Says how a changed value of the base style moves to its new value. `None` means that it jumps. */
  case SetTransition(id: NodeId, transition: Option[Transition])

  /** Starts an animation, or takes it away. The same animation again changes nothing. */
  case SetAnimation(id: NodeId, animation: Option[AnimationProperties])

  /** Says what a person can drag and drop. A node with a kind in `drag` can be dragged, and one with kinds in `drops`
    * accepts them.
    */
  case SetDragDrop(id: NodeId, drag: Option[String], drops: List[String])

  /** Replaces what a canvas shows. */
  case SetDrawing(id: NodeId, paints: List[Paint])
  case OpenWindow(id: WindowId, role: WindowRole, options: WindowOptions, rootNode: NodeId)
  case CloseWindow(id: WindowId)
  case SetWindowTitle(id: WindowId, title: String)

  /** Puts the window before the other ones of the app, and gives it the keyboard. */
  case BringWindowToFront(id: WindowId)

  /** Ends the app at once, also while a question is set. */
  case Quit

  /** From now on, a close shows this question. It replaces an earlier one. */
  case SetCloseQuestion(question: CloseQuestion)

  /** From now on, a close shows no question. */
  case ClearCloseQuestion

  /** Shows the question now, as a click on the close button does. It needs a question. */
  case AskBeforeQuit

  /** Gives an image to the shim. Many nodes can show it, and its bytes cross only here. */
  case AddImage(id: ImageId, source: ImageSource)

  /** The shim forgets the image and its decoded pixels. A node that has it shows an empty place. */
  case RemoveImage(id: ImageId)
  case WriteClipboard(text: String)

  /** The event `ClipboardRead` has the answer. */
  case ReadClipboard(request: RequestId)

  /** Replaces the key bindings of the app. */
  case SetKeyBindings(bindings: List[KeyBinding])

  /** Replaces the menus in the menu bar of the platform. A platform with no menu bar ignores it. */
  case SetMenus(menus: List[Menu])

  /** Shows the dialog that opens files or folders. The event `FilesChosen` has the answer for files, and `PathsChosen` the
    * one for folders.
    */
  case ChoosePaths(request: RequestId, kind: PathKind, options: OpenOptions)

  /** Shows the dialog for the place of a new file. The event `PathsChosen` has the answer, with at most 1 path. */
  case ChooseSavePath(request: RequestId, options: SaveOptions)
}
