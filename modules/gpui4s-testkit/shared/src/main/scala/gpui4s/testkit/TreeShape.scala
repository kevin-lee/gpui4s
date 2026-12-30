package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.core.{
  AbsoluteLength,
  Action,
  CanvasSize,
  Element,
  Focusability,
  ImageFormat,
  ImageSource,
  ImageStyle,
  Layer,
  Paint,
  StateStyles
}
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

  /** @param actions      the names of the actions that the node handles
    * @param presentation how the node shows, for example as a popup
    */
  final case class Node(depth: Int, content: Content, actions: List[Action], presentation: ReferencePresentation)

  enum Content {
    case Div(
      styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
      listeners: Set[EventKind],
      focusability: Focusability,
    )
    case Text(content: String)

    /** @param source is `None` when the image is gone */
    case Img(
      styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
      listeners: Set[EventKind],
      focusability: Focusability,
      source: Option[ImageSource],
      imageStyle: ImageStyle,
    )
    case Svg(
      styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
      listeners: Set[EventKind],
      focusability: Focusability,
      source: Option[ImageSource],
    )
    case TextField(
      styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
      listeners: Set[EventKind],
      focusability: Focusability,
      text: String,
      placeholder: String,
    )

    /** @param indexes the rows that the children are */
    case VirtualList(
      styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
      listeners: Set[EventKind],
      focusability: Focusability,
      count: Int,
      rowHeight: AbsoluteLength,
      indexes: List[Int],
    )
    case Canvas(
      styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
      listeners: Set[EventKind],
      focusability: Focusability,
      drawing: List[Paint],
    )
  }

  /** The size of each canvas for [[ofView]], and for [[ReferenceBackend.drawFrame]]. */
  val DefaultCanvasSize: CanvasSize = CanvasSize(300f, 200f)

  /** The shape that a window must have for the result of `view`. A root that is not a `div`, or that is a popup, is
    * inside a `div`. A virtual list has all its rows, and a canvas has the drawing for [[DefaultCanvasSize]].
    */
  def ofView[Msg](element: Element[Msg]): TreeShape = {
    val shape = ofElement(element)
    val root  = Node(
      0,
      Content.Div(Map.empty, Set.empty, Focusability.NotFocusable),
      List.empty,
      ReferencePresentation.default,
    )
    shape.nodes match {
      case Node(_, Content.Div(_, _, _), _, ReferencePresentation(Layer.InLayout, _, _, _, _)) :: _ | Nil => shape
      case _ :: _ => TreeShape(root :: shape.nodes.map(node => node.copy(depth = node.depth + 1)))
    }
  }

  def ofElement[Msg](element: Element[Msg]): TreeShape = {
    @tailrec
    def go(waiting: List[(Int, Element[Any])], done: List[Node]): List[Node] = waiting match {
      case Nil => done.reverse
      case (depth, Element.Mapped(inner, _)) :: rest => go((depth, inner) :: rest, done)
      case (depth, Element.Keyed(_, inner)) :: rest => go((depth, inner) :: rest, done)
      case (depth, Element.Memo(_, dependency, _, render)) :: rest => go((depth, render(dependency)) :: rest, done)
      case (depth, Element.Text(content)) :: rest =>
        go(rest, Node(depth, Content.Text(content), List.empty, ReferencePresentation.default) :: done)
      case (depth, Element.Img(styles, handlers, focus, source, imageStyle)) :: rest =>
        val content = Content.Img(
          stylesOf(styles),
          RenderedTree.listeners(handlers),
          focus.focusability,
          source.some,
          imageStyle,
        )
        go(
          rest,
          Node(
            depth,
            content,
            RenderedTree.actions(handlers),
            ReferencePresentation.of(styles.presentation, handlers)
          ) :: done
        )
      case (depth, Element.Svg(styles, handlers, focus, data)) :: rest =>
        val content = Content.Svg(
          stylesOf(styles),
          RenderedTree.listeners(handlers),
          focus.focusability,
          ImageSource.bytes(ImageFormat.Svg, data).some,
        )
        go(
          rest,
          Node(
            depth,
            content,
            RenderedTree.actions(handlers),
            ReferencePresentation.of(styles.presentation, handlers)
          ) :: done
        )
      case (depth, Element.TextField(styles, handlers, focus, text, placeholder)) :: rest =>
        val content = Content.TextField(
          stylesOf(styles),
          RenderedTree.listeners(handlers),
          focus.focusability,
          text,
          placeholder,
        )
        go(
          rest,
          Node(
            depth,
            content,
            RenderedTree.actions(handlers),
            ReferencePresentation.of(styles.presentation, handlers)
          ) :: done
        )
      case (depth, Element.Canvas(styles, handlers, focus, draw)) :: rest =>
        val content = Content.Canvas(
          stylesOf(styles),
          RenderedTree.listeners(handlers),
          focus.focusability,
          draw(DefaultCanvasSize),
        )
        go(
          rest,
          Node(
            depth,
            content,
            RenderedTree.actions(handlers),
            ReferencePresentation.of(styles.presentation, handlers)
          ) :: done
        )
      case (depth, Element.VirtualList(styles, handlers, focus, rowHeight, rows)) :: rest =>
        val indexes = (0 until rows.count).toList
        val content = Content.VirtualList(
          stylesOf(styles),
          RenderedTree.listeners(handlers),
          focus.focusability,
          rows.count,
          rowHeight,
          indexes,
        )
        go(
          indexes.map(index => (depth + 1, rows.elementAt(index))) ::: rest,
          Node(
            depth,
            content,
            RenderedTree.actions(handlers),
            ReferencePresentation.of(styles.presentation, handlers)
          ) :: done
        )
      case (depth, Element.Div(styles, handlers, focus, children)) :: rest =>
        val content = Content.Div(stylesOf(styles), RenderedTree.listeners(handlers), focus.focusability)
        go(
          children.map((depth + 1, _)) ::: rest,
          Node(
            depth,
            content,
            RenderedTree.actions(handlers),
            ReferencePresentation.of(styles.presentation, handlers)
          ) :: done
        )
    }
    TreeShape(go(List((0, element)), List.empty))
  }

  /** The shape of a node and everything below it. It is `None` when a node is missing. */
  def ofReference(tree: ReferenceTree, root: NodeId): Option[TreeShape] = {
    @tailrec
    def go(waiting: List[(Int, NodeId)], done: List[Node]): Option[List[Node]] = waiting match {
      case Nil => done.reverse.some
      case (depth, id) :: rest =>
        val actions      = tree.actions.getOrElse(id, List.empty)
        val presentation = tree.presentations.getOrElse(id, ReferencePresentation.default)
        tree.nodes.get(id) match {
          case Some(ReferenceNode.Text(content)) =>
            go(rest, Node(depth, Content.Text(content), List.empty, ReferencePresentation.default) :: done)
          case Some(ReferenceNode.Img(styles, listeners, focusability, image, imageStyle)) =>
            val source = image.flatMap(tree.images.get)
            go(
              rest,
              Node(
                depth,
                Content.Img(styles, listeners, focusability, source, imageStyle),
                actions,
                presentation
              ) :: done
            )
          case Some(ReferenceNode.Svg(styles, listeners, focusability, image)) =>
            val source = image.flatMap(tree.images.get)
            go(rest, Node(depth, Content.Svg(styles, listeners, focusability, source), actions, presentation) :: done)
          case Some(ReferenceNode.TextField(styles, listeners, focusability, text, placeholder)) =>
            val content = Content.TextField(styles, listeners, focusability, text.text, placeholder)
            go(rest, Node(depth, content, actions, presentation) :: done)
          case Some(ReferenceNode.Canvas(styles, listeners, focusability, drawing)) =>
            go(
              rest,
              Node(depth, Content.Canvas(styles, listeners, focusability, drawing), actions, presentation) :: done
            )
          case Some(ReferenceNode.VirtualList(styles, listeners, focusability, children, rows)) =>
            val content = Content.VirtualList(
              styles,
              listeners,
              focusability,
              rows.count.value,
              rows.height,
              rows.indexes.map(_.value),
            )
            go(children.toList.map((depth + 1, _)) ::: rest, Node(depth, content, actions, presentation) :: done)
          case Some(ReferenceNode.Div(styles, listeners, focusability, children)) =>
            val content = Content.Div(styles, listeners, focusability)
            go(children.toList.map((depth + 1, _)) ::: rest, Node(depth, content, actions, presentation) :: done)
          case None => none
        }
    }
    go(List((0, root)), List.empty).map(TreeShape(_))
  }

  /** A state with no property is not in the result, as in [[ReferenceNode.Div]]. */
  private def stylesOf(styles: StateStyles): Map[StyleState, Map[StylePropertyName, StyleProperty]] =
    List(
      StyleState.Base         -> styles.base,
      StyleState.Hover        -> styles.hover,
      StyleState.Active       -> styles.active,
      StyleState.InFocus      -> styles.inFocus,
      StyleState.Focus        -> styles.focus,
      StyleState.FocusVisible -> styles.focusVisible,
      StyleState.DragOver     -> styles.dragOver,
    )
      .map {
        case (state, style) => state -> StyleProperties.of(style).map(property => property.name -> property).toMap
      }
      .filter { case (_, properties) => properties.nonEmpty }
      .toMap

}
