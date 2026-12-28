package gpui4s.runtime

import cats.data.{AndThen, Chain}
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*

import scala.annotation.tailrec

/** The click handlers of a rendered tree, by node. The handlers never go to the backend.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final private[gpui4s] case class HandlerTable[Msg](clicks: Map[NodeId, ClickEvent => Option[Msg]])
private[gpui4s] object HandlerTable {

  def empty[Msg]: HandlerTable[Msg] = HandlerTable(Map.empty)

  extension [Msg](table: HandlerTable[Msg]) {
    def click(id: NodeId): Option[ClickEvent => Option[Msg]] = table.clicks.get(id)

    def withClick(id: NodeId, handler: Option[ClickEvent => Option[Msg]]): HandlerTable[Msg] =
      HandlerTable(table.clicks.updatedWith(id)(_ => handler))

    def without(ids: List[NodeId]): HandlerTable[Msg] = HandlerTable(table.clicks -- ids)
  }
}

/** What the backend shows for one node. */
private[gpui4s] enum RenderedNode {
  case Div(style: Style, listeners: Set[EventKind], children: Vector[NodeId])
  case Text(content: String)
}

/** The tree that the backend has now, with the ID of each node.
  *
  * The nodes are in a table and not inside each other, so no function needs recursion.
  *
  * @param root     always a `Div`. The protocol cannot change the root of a window, so a root that is a text goes into a
  *                 `Div`
  * @param nextId   the ID of the next node. An ID is never used again
  */
final private[gpui4s] case class RenderedTree[Msg](
  root: NodeId,
  nodes: Map[NodeId, RenderedNode],
  handlers: HandlerTable[Msg],
  nextId: Long,
)
private[gpui4s] object RenderedTree {

  /** The new tree, and the commands that make it. */
  final case class Rendering[Msg](tree: RenderedTree[Msg], commands: List[Command])

  private val Root: NodeId = NodeId(1L)

  /** Makes a tree for the first element. The caller opens a window with the root. */
  def create[Msg](element: Element[Msg]): Rendering[Msg] = {
    val start = RenderedTree[Msg](Root, Map.empty, HandlerTable.empty, Root.value + 1L)
    run(Work(start, Chain.empty), List(Task.Create(Root, rootShape(element), none)))
  }

  /** Changes the tree to show `element`.
    *
    * It matches children by their position. A node keeps its ID when the element at its position has the same kind.
    * If not, the node is removed and a new node takes its place.
    */
  def update[Msg](tree: RenderedTree[Msg], element: Element[Msg]): Rendering[Msg] =
    run(Work(tree, Chain.empty), List(Task.Update(tree.root, rootShape(element))))

  /** An element with its handlers changed to the message type of the app. */
  private enum Pending[Msg] {
    case Of[A, Msg](element: Element[A], toMsg: AndThen[A, Msg]) extends Pending[Msg]
  }

  /** One level of an element, with no `Mapped`. */
  private enum Shape[Msg] {
    case Div(style: Style, handler: Option[ClickEvent => Option[Msg]], children: List[Pending[Msg]])
    case Text(content: String)
  }

  private def shapeOf[Msg](pending: Pending[Msg]): Shape[Msg] = pending match {
    case Pending.Of(element, toMsg) => shape(element, toMsg)
  }

  /** `AndThen` composes the functions of many `Mapped` levels without a deep call. */
  @tailrec
  private def shape[A, Msg](element: Element[A], toMsg: AndThen[A, Msg]): Shape[Msg] = element match {
    case Element.Mapped(inner, f) => shape(inner, AndThen(f).andThen(toMsg))
    case Element.Text(content) => Shape.Text(content)
    case Element.Div(style, handler, children) =>
      Shape.Div(style, handler.map(_.andThen(_.map(toMsg))), children.map(Pending.Of(_, toMsg)))
  }

  private def rootShape[Msg](element: Element[Msg]): Shape[Msg] =
    shape(element, AndThen(identity[Msg])) match {
      case root @ Shape.Div(_, _, _) => root
      case Shape.Text(content) =>
        Shape.Div(Style.empty, none, List(Pending.Of(Element.Text(content), AndThen(identity[Msg]))))
    }

  final private case class Place(parent: NodeId, index: ChildIndex)

  private enum Task[Msg] {
    case Create(id: NodeId, shape: Shape[Msg], place: Option[Place])
    case Update(id: NodeId, shape: Shape[Msg])
  }

  final private case class Work[Msg](tree: RenderedTree[Msg], commands: Chain[Command])

  @tailrec
  private def run[Msg](work: Work[Msg], tasks: List[Task[Msg]]): Rendering[Msg] = tasks match {
    case Nil => Rendering(work.tree, work.commands.toList)
    case task :: rest =>
      val (next, more) = step(work, task)
      run(next, more ::: rest)
  }

  private def step[Msg](work: Work[Msg], task: Task[Msg]): (Work[Msg], List[Task[Msg]]) = task match {
    case Task.Create(id, Shape.Text(content), place) =>
      val commands = List(Command.CreateNode(id, NodeKind.Text), Command.SetText(id, content))
      (put(work, id, RenderedNode.Text(content), none, commands ::: insert(id, place)), List.empty)

    case Task.Create(id, Shape.Div(style, handler, children), place) =>
      val events   = listeners(handler)
      val commands =
        Command.CreateNode(id, NodeKind.Div) ::
          StyleProperties.commands(id, Style.empty, style) :::
          Option.when(events.nonEmpty)(Command.SetListeners(id, events)).toList
      val plan     = planChildren(work.tree, id, Vector.empty, children.map(shapeOf))
      val node     = RenderedNode.Div(style, events, plan.ids)
      (
        put(work.copy(tree = plan.tree), id, node, handler, commands ::: insert(id, place)),
        plan.tasks,
      )

    case Task.Update(id, shape) =>
      (work.tree.nodes.get(id), shape) match {
        case (Some(RenderedNode.Div(oldStyle, oldEvents, oldChildren)), Shape.Div(style, handler, children)) =>
          val events   = listeners(handler)
          val plan     = planChildren(work.tree, id, oldChildren, children.map(shapeOf))
          val commands =
            StyleProperties.commands(id, oldStyle, style) :::
              Option.when(events =!= oldEvents)(Command.SetListeners(id, events)).toList :::
              plan.removals
          val node     = RenderedNode.Div(style, events, plan.ids)
          (put(work.copy(tree = plan.tree), id, node, handler, commands), plan.tasks)

        case (Some(RenderedNode.Text(old)), Shape.Text(content)) =>
          val commands = Option.when(old =!= content)(Command.SetText(id, content)).toList
          (put(work, id, RenderedNode.Text(content), none, commands), List.empty)

        /* `planChildren` makes an update only for a node of the same kind, and the root is always a `Div`. */
        case (Some(RenderedNode.Div(_, _, _)), Shape.Text(_)) | (Some(RenderedNode.Text(_)), Shape.Div(_, _, _)) |
             (None, _) =>
          (work, List.empty)
      }
  }

  private def put[Msg](
    work: Work[Msg],
    id: NodeId,
    node: RenderedNode,
    handler: Option[ClickEvent => Option[Msg]],
    commands: List[Command],
  ): Work[Msg] =
    Work(
      work.tree.copy(nodes = work.tree.nodes.updated(id, node), handlers = work.tree.handlers.withClick(id, handler)),
      work.commands ++ Chain.fromSeq(commands),
    )

  private def insert(id: NodeId, place: Option[Place]): List[Command] =
    place.map { case Place(parent, index) => Command.InsertChild(parent, index, id) }.toList

  private def listeners[Msg](handler: Option[ClickEvent => Option[Msg]]): Set[EventKind] =
    handler.fold(Set.empty[EventKind])(_ => Set(EventKind.Click))

  final private case class ChildPlan[Msg](
    tree: RenderedTree[Msg],
    ids: Vector[NodeId],
    removals: List[Command],
    tasks: List[Task[Msg]],
  )

  /** Decides which children stay, go and come. All removals run before the first insertion, and the insertions run from
    * the first place to the last. So each index is valid when the backend uses it.
    */
  private def planChildren[Msg](
    tree: RenderedTree[Msg],
    parent: NodeId,
    old: Vector[NodeId],
    shapes: List[Shape[Msg]],
  ): ChildPlan[Msg] = {
    val (nextId, planned) = shapes.zipWithIndex.mapAccumulate(tree.nextId) {
      case (nextId, (shape, index)) =>
        old.lift(index).filter(id => tree.nodes.get(id).exists(sameKind(_, shape))) match {
          case Some(id) => (nextId, (id, Task.Update(id, shape)))
          case None =>
            val id    = NodeId(nextId)
            val place = Place(parent, ChildIndex.unsafeFrom(index))
            (nextId + 1L, (id, Task.Create(id, shape, place.some)))
        }
    }
    val ids               = planned.map { case (id, _) => id }.toVector
    val kept              = ids.toSet
    val removed           = old.filterNot(kept.contains).toList
    val gone              = descendants(tree.nodes, removed, List.empty)
    ChildPlan(
      tree.copy(nodes = tree.nodes -- gone, handlers = tree.handlers.without(gone), nextId = nextId),
      ids,
      removed.flatMap(id => List(Command.RemoveChild(parent, id), Command.RemoveNode(id))),
      planned.map { case (_, task) => task },
    )
  }

  private def sameKind[Msg](node: RenderedNode, shape: Shape[Msg]): Boolean = (node, shape) match {
    case (RenderedNode.Div(_, _, _), Shape.Div(_, _, _)) | (RenderedNode.Text(_), Shape.Text(_)) => true
    case (RenderedNode.Div(_, _, _), Shape.Text(_)) | (RenderedNode.Text(_), Shape.Div(_, _, _)) => false
  }

  /** The given nodes and all nodes below them. */
  @tailrec
  private def descendants(nodes: Map[NodeId, RenderedNode], ids: List[NodeId], found: List[NodeId]): List[NodeId] =
    ids match {
      case Nil => found
      case id :: rest =>
        val children = nodes.get(id) match {
          case Some(RenderedNode.Div(_, _, children)) => children.toList
          case Some(RenderedNode.Text(_)) | None => List.empty
        }
        descendants(nodes, children ::: rest, id :: found)
    }

}
