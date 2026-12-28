package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}
import gpui4s.core.Pixels

/** What a node of the retained tree is. */
enum NodeKind derives Eq, Show {
  case Div
  case Text
}

/** The kind of event that a node can listen to. */
enum EventKind derives Eq, Show {
  case Click
}

/** How a new window looks. The size is the size of the window content. */
final case class WindowOptions(title: String, width: Pixels, height: Pixels) derives Eq, Show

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
  case OpenWindow(id: WindowId, options: WindowOptions, rootNode: NodeId)
  case CloseWindow(id: WindowId)
  case SetWindowTitle(id: WindowId, title: String)
  case Quit
}
