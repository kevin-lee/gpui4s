package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}
import gpui4s.core.{CloseQuestion, Focusability, WindowOptions}

/** What a node of the retained tree is. */
enum NodeKind derives Eq, Show {
  case Div
  case Text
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
  case OpenWindow(id: WindowId, options: WindowOptions, rootNode: NodeId)
  case CloseWindow(id: WindowId)
  case SetWindowTitle(id: WindowId, title: String)

  /** Ends the app at once, also while a question is set. */
  case Quit

  /** From now on, a close shows this question. It replaces an earlier one. */
  case SetCloseQuestion(question: CloseQuestion)

  /** From now on, a close shows no question. */
  case ClearCloseQuestion

  /** Shows the question now, as a click on the close button does. It needs a question. */
  case AskBeforeQuit
}
