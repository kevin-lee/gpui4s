package gpui4s.runtime

import cats.data.AndThen
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*

import scala.annotation.tailrec

/** The key that a child has for its parent. */
private[gpui4s] enum ChildKey {
  case Absent

  /** Only this child has the key, or it is the first one that has it. */
  case Unique(key: Key)

  /** A child before this one has the same key, so this child matches by its position. */
  case Duplicate(key: Key)
}
private[gpui4s] object ChildKey {
  extension (childKey: ChildKey) {

    /** The key that the app gave. */
    def declared: Option[Key] = childKey match {
      case ChildKey.Absent => none
      case ChildKey.Unique(key) => key.some
      case ChildKey.Duplicate(key) => key.some
    }
  }
}

/** What an `img` or an `svg` shows. */
private[gpui4s] enum Picture {
  case Img(imageSource: ImageSource, style: ImageStyle)
  case Svg(data: ImageBytes)
}
private[gpui4s] object Picture {
  extension (picture: Picture) {
    def kind: NodeKind = picture match {
      case Picture.Img(_, _) => NodeKind.Img
      case Picture.Svg(_) => NodeKind.Svg
    }

    def source: ImageSource = picture match {
      case Picture.Img(source, _) => source
      case Picture.Svg(data) => ImageSource.bytes(ImageFormat.Svg, data)
    }

    def imageStyle: ImageStyle = picture match {
      case Picture.Img(_, style) => style
      case Picture.Svg(_) => ImageStyle.default
    }
  }
}

/** What the backend shows for one node, with everything below it.
  *
  * The tree can have a great depth, so each function that goes through it must be a loop. No code calls `==`,
  * `hashCode` or `toString`, because Scala makes them recursive.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[gpui4s] enum Rendered[+Msg] {

  /** `keys` has one item for each child. It is empty when no child has a key. */
  case Div[+Msg](
    nodeId: NodeId,
    styles: StateStyles,
    handlers: Handlers[Msg],
    focus: FocusOptions,
    keys: List[ChildKey],
    children: List[Rendered[Msg]],
  ) extends Rendered[Msg]

  case Text(nodeId: NodeId, content: String)

  /** An `img` or an `svg`. */
  case Image[+Msg](
    nodeId: NodeId,
    styles: StateStyles,
    handlers: Handlers[Msg],
    focus: FocusOptions,
    picture: Picture,
  ) extends Rendered[Msg]

  /** @param content the text of the last `view`. [[Fields]] has the text in the window */
  case Field[+Msg](
    nodeId: NodeId,
    styles: StateStyles,
    handlers: Handlers[Msg],
    focus: FocusOptions,
    content: String,
    placeholder: String,
  ) extends Rendered[Msg]

  /** [[Lists]] has the rows. */
  case VirtualList[+Msg](nodeId: NodeId, styles: StateStyles, handlers: Handlers[Msg], focus: FocusOptions)
      extends Rendered[Msg]

  /** [[Canvases]] has the function and the drawing. */
  case Canvas[+Msg](nodeId: NodeId, styles: StateStyles, handlers: Handlers[Msg], focus: FocusOptions)
      extends Rendered[Msg]

  /** The result of a memo. It has the same node as `inner`.
    *
    * `inner` has the handlers without the functions around the memo. So a new `toMsg` changes the messages of the whole
    * subtree, and the diff does not go into it.
    *
    * @param dependency the one that made `inner`
    */
  case Memo[D, A, +Msg](
    nodeId: NodeId,
    site: MemoSite[D],
    dependency: D,
    inner: Rendered[A],
    toMsg: AndThen[A, Msg],
  ) extends Rendered[Msg]
}
private[gpui4s] object Rendered {

  extension [Msg](rendered: Rendered[Msg]) {

    def id: NodeId = rendered match {
      case Rendered.Div(id, _, _, _, _, _) => id
      case Rendered.Text(id, _) => id
      case Rendered.Image(id, _, _, _, _) => id
      case Rendered.Field(id, _, _, _, _, _) => id
      case Rendered.VirtualList(id, _, _, _) => id
      case Rendered.Canvas(id, _, _, _) => id
      case Rendered.Memo(id, _, _, _, _) => id
    }

    /** The handlers of the node with this ID, with their messages changed to the type of the app. It is `None` when no
      * `Div` has the ID.
      *
      * It goes through the tree, because a table would need an update in each pass. [[Loop]] keeps the result for the
      * other events of a pass, so the many moves of the mouse in one frame need one search for each node.
      */
    def handlers(id: NodeId, lists: Lists): Option[Handlers[Msg]] =
      find(List(Siblings.Of(List(rendered), identityOf)), id, lists)

    /** The text of the last `view` for a text field. */
    def fieldText(id: NodeId, lists: Lists): Option[String] = findFieldText(List(rendered), id, lists)

    /** The first node with this handle, from the root down and from the first child to the last. */
    def focusTarget(handle: FocusHandle, lists: Lists): Option[NodeId] = findFocus(List(rendered), handle, lists)
  }

  @tailrec
  private def findFocus(waiting: List[Rendered[Any]], handle: FocusHandle, lists: Lists): Option[NodeId] =
    waiting match {
      case Nil => none
      case Rendered.Div(id, _, _, focus, _, children) :: rest =>
        if (focus.handle.contains(handle)) id.some else findFocus(children ::: rest, handle, lists)
      case Rendered.Text(_, _) :: rest => findFocus(rest, handle, lists)
      case Rendered.Image(id, _, _, focus, _) :: rest =>
        if (focus.handle.contains(handle)) id.some else findFocus(rest, handle, lists)
      case Rendered.Field(id, _, _, focus, _, _) :: rest =>
        if (focus.handle.contains(handle)) id.some else findFocus(rest, handle, lists)
      case Rendered.Canvas(id, _, _, focus) :: rest =>
        if (focus.handle.contains(handle)) id.some else findFocus(rest, handle, lists)
      case Rendered.VirtualList(id, _, _, focus) :: rest =>
        if (focus.handle.contains(handle)) id.some else findFocus(lists.rowsOf[Any](id) ::: rest, handle, lists)
      case Rendered.Memo(_, _, _, inner, _) :: rest => findFocus(inner :: rest, handle, lists)
    }

  @tailrec
  private def findFieldText(waiting: List[Rendered[Any]], id: NodeId, lists: Lists): Option[String] = waiting match {
    case Nil => none
    case Rendered.Field(nodeId, _, _, _, content, _) :: rest =>
      if (nodeId === id) content.some else findFieldText(rest, id, lists)
    case Rendered.Div(_, _, _, _, _, children) :: rest => findFieldText(children ::: rest, id, lists)
    case (Rendered.Text(_, _) | Rendered.Image(_, _, _, _, _) | Rendered.Canvas(_, _, _, _)) :: rest =>
      findFieldText(rest, id, lists)
    case Rendered.VirtualList(list, _, _, _) :: rest => findFieldText(lists.rowsOf[Any](list) ::: rest, id, lists)
    case Rendered.Memo(_, _, _, inner, _) :: rest => findFieldText(inner :: rest, id, lists)
  }

  private def identityOf[A]: AndThen[A, A] = AndThen(identity[A])

  /** The rows have the type of the messages of their list. */
  private def rowsOf[A](lists: Lists, list: Rendered[A]): List[Rendered[A]] = lists.rowsOf[A](list.id)

  /** Nodes that wait for the search, with the function that changes their messages to the type of the app. */
  private enum Siblings[Msg] {
    case Of[A, Msg](nodes: List[Rendered[A]], toMsg: AndThen[A, Msg]) extends Siblings[Msg]
  }

  @tailrec
  private def find[Msg](waiting: List[Siblings[Msg]], id: NodeId, lists: Lists): Option[Handlers[Msg]] = waiting match {
    case Nil => none
    case Siblings.Of(Nil, _) :: rest => find(rest, id, lists)
    case Siblings.Of(node :: nodes, toMsg) :: rest =>
      val others = if (nodes.isEmpty) rest else Siblings.Of(nodes, toMsg) :: rest
      node match {
        case Rendered.Div(nodeId, _, handlers, _, _, children) =>
          if (nodeId === id)
            handlers.map(toMsg).some
          else
            find(if (children.isEmpty) others else Siblings.Of(children, toMsg) :: others, id, lists)
        case Rendered.Text(_, _) => find(others, id, lists)
        case Rendered.Image(nodeId, _, handlers, _, _) =>
          if (nodeId === id) handlers.map(toMsg).some else find(others, id, lists)
        case Rendered.Field(nodeId, _, handlers, _, _, _) =>
          if (nodeId === id) handlers.map(toMsg).some else find(others, id, lists)
        case Rendered.Canvas(nodeId, _, handlers, _) =>
          if (nodeId === id) handlers.map(toMsg).some else find(others, id, lists)
        case Rendered.VirtualList(nodeId, _, handlers, _) =>
          if (nodeId === id)
            handlers.map(toMsg).some
          else
            find(Siblings.Of(rowsOf(lists, node), toMsg) :: others, id, lists)
        case Rendered.Memo(_, _, _, inner, innerToMsg) =>
          find(Siblings.Of(List(inner), innerToMsg.andThen(toMsg)) :: others, id, lists)
      }
  }

}
