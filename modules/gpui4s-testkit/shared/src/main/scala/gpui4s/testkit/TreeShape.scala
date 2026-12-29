package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.core.{Element, StateStyles}
import gpui4s.protocol.*
import gpui4s.runtime.{RenderedTree, StyleProperties}

import scala.annotation.tailrec

/** What a tree shows, without node IDs and without handlers. A test can compare an element with a reference tree.
  *
  * It has the nodes in one list, from the root down and from the first child to the last, each with its depth.
  * So `==` does not overflow the stack for a deep tree.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class TreeShape(nodes: List[TreeShape.Node])
object TreeShape {

  final case class Node(depth: Int, content: Content)

  enum Content {
    case Div(styles: Map[StyleState, Map[StylePropertyName, StyleProperty]], listeners: Set[EventKind])
    case Text(content: String)
  }

  /** The shape that a window must have for the result of `view`. A root that is a text is inside a `div`. */
  def ofView[Msg](element: Element[Msg]): TreeShape = {
    val shape = ofElement(element)
    shape.nodes match {
      case Node(_, Content.Text(_)) :: _ =>
        TreeShape(
          Node(0, Content.Div(Map.empty, Set.empty)) :: shape.nodes.map(node => node.copy(depth = node.depth + 1))
        )
      case Node(_, Content.Div(_, _)) :: _ | Nil => shape
    }
  }

  def ofElement[Msg](element: Element[Msg]): TreeShape = {
    @tailrec
    def go(waiting: List[(Int, Element[Any])], done: List[Node]): List[Node] = waiting match {
      case Nil => done.reverse
      case (depth, Element.Mapped(inner, _)) :: rest => go((depth, inner) :: rest, done)
      case (depth, Element.Keyed(_, inner)) :: rest => go((depth, inner) :: rest, done)
      case (depth, Element.Memo(_, dependency, _, render)) :: rest => go((depth, render(dependency)) :: rest, done)
      case (depth, Element.Text(content)) :: rest => go(rest, Node(depth, Content.Text(content)) :: done)
      case (depth, Element.Div(styles, handlers, children)) :: rest =>
        val content = Content.Div(stylesOf(styles), RenderedTree.listeners(handlers))
        go(children.map((depth + 1, _)) ::: rest, Node(depth, content) :: done)
    }
    TreeShape(go(List((0, element)), List.empty))
  }

  /** The shape of a node and everything below it. It is `None` when a node is missing. */
  def ofReference(tree: ReferenceTree, root: NodeId): Option[TreeShape] = {
    @tailrec
    def go(waiting: List[(Int, NodeId)], done: List[Node]): Option[List[Node]] = waiting match {
      case Nil => done.reverse.some
      case (depth, id) :: rest =>
        tree.nodes.get(id) match {
          case Some(ReferenceNode.Text(content)) => go(rest, Node(depth, Content.Text(content)) :: done)
          case Some(ReferenceNode.Div(styles, listeners, children)) =>
            go(children.toList.map((depth + 1, _)) ::: rest, Node(depth, Content.Div(styles, listeners)) :: done)
          case None => none
        }
    }
    go(List((0, root)), List.empty).map(TreeShape(_))
  }

  /** A state with no property is not in the result, as in [[ReferenceNode.Div]]. */
  private def stylesOf(styles: StateStyles): Map[StyleState, Map[StylePropertyName, StyleProperty]] =
    List(StyleState.Base -> styles.base, StyleState.Hover -> styles.hover, StyleState.Active -> styles.active)
      .map {
        case (state, style) => state -> StyleProperties.of(style).map(property => property.name -> property).toMap
      }
      .filter { case (_, properties) => properties.nonEmpty }
      .toMap

}
