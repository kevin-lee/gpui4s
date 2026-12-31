package gpui4s.testkit

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.{
  AbsoluteLength,
  Action,
  CloseQuestion,
  Focusability,
  Handlers,
  ImageFormat,
  ImageSource,
  ImageStyle,
  KeyBinding,
  Layer,
  Menu,
  Paint,
  Pixels,
  Presentation,
  Transition,
  WindowOptions
}
import gpui4s.protocol.*
import gpui4s.runtime.{RenderedTree, StyleProperties}

import scala.annotation.tailrec

/** Why the reference tree did not accept a command.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum ReferenceError derives Eq, Show {
  case NotDecoded(error: ProtocolError)
  case UnknownMessages(codes: List[Int])
  case UnknownNode(id: NodeId)
  case DuplicateNode(id: NodeId)

  /** The command needs a node of a different kind. */
  case WrongKind(id: NodeId, expected: NodeKind)

  /** `size` is the number of children that the parent has. */
  case IndexOutOfRange(parent: NodeId, index: ChildIndex, size: Int)

  /** The node has a parent, or a window shows it, so it cannot be inserted, removed or shown again. */
  case NodeInUse(id: NodeId)
  case NotAChild(parent: NodeId, child: NodeId)

  /** The parent is the child, or is below the child. */
  case Cycle(parent: NodeId, child: NodeId)
  case UnknownWindow(id: WindowId)
  case DuplicateWindow(id: WindowId)

  /** `FocusNode` needs a node that can have the focus. */
  case NotFocusable(id: NodeId)

  /** `AskBeforeQuit` needs a question. */
  case NoCloseQuestion
  case UnknownImage(id: ImageId)
  case DuplicateImage(id: ImageId)

  /** A node of the kind `Svg` needs the bytes of an SVG image. */
  case NotSvg(id: ImageId)

  /** `SetRows` needs no index, or one for each child. Each one must be larger than the one before it and smaller than
    * the number of rows.
    */
  case WrongRows(id: NodeId)
}
object ReferenceError {

  extension (referenceError: ReferenceError) {

    /** The Rust shim gives the same text for the same error. */
    def message: String = referenceError match {
      case ReferenceError.NotDecoded(error) => error.message
      case ReferenceError.UnknownMessages(codes) =>
        s"The batch has messages with these unknown codes: ${codes.mkString_(", ")}"
      case ReferenceError.UnknownNode(id) => s"The node ${id.value.show} does not exist"
      case ReferenceError.DuplicateNode(id) => s"The node ${id.value.show} exists already"
      case ReferenceError.WrongKind(id, expected) => s"The node ${id.value.show} is not a ${expected.show}"
      case ReferenceError.IndexOutOfRange(parent, index, size) =>
        s"The index ${index.value.show} is not valid for the node ${parent.value.show}, which has ${size.show} children"
      case ReferenceError.NodeInUse(id) => s"The node ${id.value.show} has a parent, or a window shows it"
      case ReferenceError.NotAChild(parent, child) =>
        s"The node ${child.value.show} is not a child of the node ${parent.value.show}"
      case ReferenceError.Cycle(parent, child) =>
        s"The node ${child.value.show} cannot be inside the node ${parent.value.show}, " +
          "which is the same node or is below it"
      case ReferenceError.UnknownWindow(id) => s"The window ${id.value.show} does not exist"
      case ReferenceError.DuplicateWindow(id) => s"The window ${id.value.show} exists already"
      case ReferenceError.NotFocusable(id) => s"The node ${id.value.show} cannot have the focus"
      case ReferenceError.NoCloseQuestion => "No close question is set"
      case ReferenceError.UnknownImage(id) => s"The image ${id.value.show} does not exist"
      case ReferenceError.DuplicateImage(id) => s"The image ${id.value.show} exists already"
      case ReferenceError.NotSvg(id) => s"The image ${id.value.show} does not have the bytes of an SVG"
      case ReferenceError.WrongRows(id) =>
        s"The indexes of the rows are not valid for the children of the node ${id.value.show}"
    }
  }
}

/** A node as the backend keeps it. The functions of the app are not here, because they never leave the runtime. */
enum ReferenceNode {

  /** @param styles has a state only when the style of that state has a property */
  case Div(
    styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
    listeners: Set[EventKind],
    focusability: Focusability,
    children: Vector[NodeId],
  )
  case Text(content: String)

  /** @param image can be an image that is gone, and then the node shows an empty place */
  case Img(
    styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
    listeners: Set[EventKind],
    focusability: Focusability,
    image: Option[ImageId],
    imageStyle: ImageStyle,
  )

  /** @param image as for `Img` */
  case Svg(
    styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
    listeners: Set[EventKind],
    focusability: Focusability,
    image: Option[ImageId],
  )

  /** @param text the last text that Scala gave. What a person typed is not here, because no command says it */
  case TextField(
    styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
    listeners: Set[EventKind],
    focusability: Focusability,
    text: FieldText,
    placeholder: String,
  )

  case VirtualList(
    styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
    listeners: Set[EventKind],
    focusability: Focusability,
    children: Vector[NodeId],
    rows: ReferenceRows,
  )

  /** @param drawing is empty until the first `SetDrawing` */
  case Canvas(
    styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
    listeners: Set[EventKind],
    focusability: Focusability,
    drawing: List[Paint],
  )
}

/** Which rows of a virtual list its children are.
  *
  * @param count   the number of rows of the whole list
  * @param indexes one index for each child. It is empty when the children changed after the last `SetRows`
  */
final case class ReferenceRows(count: RowCount, height: AbsoluteLength, indexes: List[RowIndex]) derives Eq, Show
object ReferenceRows {
  val empty: ReferenceRows = ReferenceRows(RowCount(0), AbsoluteLength.InPixels(Pixels(0f)), List.empty)
}

/** The text of a `SetFieldText`. */
final case class FieldText(revision: TextRevision, update: TextUpdate, text: String) derives Eq, Show
object FieldText {
  val empty: FieldText = FieldText(TextRevision(0L), TextUpdate.Correct, "")
}

/** How a node shows and what a person can drag and drop, in addition to its styles. It is a [[gpui4s.core.Presentation]]
  * with the properties of the styles.
  *
  * @param drag  the kind that the node is when a person drags it
  * @param drops the kinds that the node accepts
  */
final case class ReferencePresentation(
  layer: Layer,
  transition: Option[Transition],
  animation: Option[AnimationProperties],
  drag: Option[String],
  drops: List[String],
) derives Eq,
      Show
object ReferencePresentation {
  val default: ReferencePresentation = ReferencePresentation(Layer.InLayout, none, none, none, List.empty)

  def of(presentation: Presentation, handlers: Handlers[Any]): ReferencePresentation =
    ReferencePresentation(
      presentation.layer,
      presentation.transition,
      presentation.animation.map(StyleProperties.ofAnimation),
      RenderedTree.dragOf(handlers),
      RenderedTree.dropsOf(handlers),
    )
}

final case class ReferenceWindow(role: WindowRole, options: WindowOptions, root: NodeId) derives Eq, Show

/** The state of an app. */
enum AppState derives Eq, Show {
  case Open
  case Quit
}

/** The retained tree of a backend as immutable data. It shows what each command means, and the tree of the Rust shim
  * must do the same.
  *
  * @param parents       the parent of each node that has one
  * @param actions       the names of the actions of each node that handles some
  * @param presentations how each node shows that does not show in the default way
  * @param menus         the menus of the platform
  * @param closeQuestion what a person gets before a close. `None` means that a close needs no question
  */
final case class ReferenceTree(
  nodes: Map[NodeId, ReferenceNode],
  parents: Map[NodeId, NodeId],
  actions: Map[NodeId, List[Action]],
  presentations: Map[NodeId, ReferencePresentation],
  windows: Map[WindowId, ReferenceWindow],
  images: Map[ImageId, ImageSource],
  closeQuestion: Option[CloseQuestion],
  keyBindings: List[KeyBinding],
  menus: List[Menu],
  app: AppState,
)
object ReferenceTree {

  type Applied[A] = Either[ReferenceError, A]

  val empty: ReferenceTree =
    ReferenceTree(
      Map.empty,
      Map.empty,
      Map.empty,
      Map.empty,
      Map.empty,
      Map.empty,
      none[CloseQuestion],
      List.empty,
      List.empty,
      AppState.Open,
    )

  /** What each node has that is not a text. */
  final private case class Frame(
    styles: Map[StyleState, Map[StylePropertyName, StyleProperty]],
    listeners: Set[EventKind],
    focusability: Focusability,
  )

  final private case class Container(children: Vector[NodeId], withChildren: Vector[NodeId] => ReferenceNode)

  extension (tree: ReferenceTree) {

    /** Decodes a batch and applies it. An unknown message is an error here, because the batch comes from the same
      * version of gpui4s. After an error, use the tree from before the batch.
      */
    def applyBatch(bytes: Array[Byte]): Applied[ReferenceTree] =
      CommandCodec.decode(bytes).leftMap(ReferenceError.NotDecoded(_)).flatMap {
        case Batch(commands, Nil) => tree.applyAll(commands)
        case Batch(_, skipped) => ReferenceError.UnknownMessages(skipped).asLeft
      }

    def applyAll(commands: List[Command]): Applied[ReferenceTree] =
      commands.foldLeftM[Applied, ReferenceTree](tree)(_.applyCommand(_))

    def applyCommand(command: Command): Applied[ReferenceTree] = command match {
      case Command.CreateNode(id, kind) =>
        val node = kind match {
          case NodeKind.Div => ReferenceNode.Div(Map.empty, Set.empty, Focusability.NotFocusable, Vector.empty)
          case NodeKind.Text => ReferenceNode.Text("")
          case NodeKind.Img =>
            ReferenceNode.Img(Map.empty, Set.empty, Focusability.NotFocusable, none[ImageId], ImageStyle.default)
          case NodeKind.Svg => ReferenceNode.Svg(Map.empty, Set.empty, Focusability.NotFocusable, none[ImageId])
          case NodeKind.TextField =>
            ReferenceNode.TextField(Map.empty, Set.empty, Focusability.NotFocusable, FieldText.empty, "")
          case NodeKind.VirtualList =>
            ReferenceNode
              .VirtualList(Map.empty, Set.empty, Focusability.NotFocusable, Vector.empty, ReferenceRows.empty)
          case NodeKind.Canvas => ReferenceNode.Canvas(Map.empty, Set.empty, Focusability.NotFocusable, List.empty)
        }
        Either.cond(!tree.nodes.contains(id), tree.put(id, node), ReferenceError.DuplicateNode(id))

      case Command.RemoveNode(id) =>
        tree.node(id).flatMap(_ => tree.free(id)).map { _ =>
          val gone = tree.descendants(List(id), List.empty)
          tree.copy(
            nodes = tree.nodes -- gone,
            parents = tree.parents -- gone,
            actions = tree.actions -- gone,
            presentations = tree.presentations -- gone,
          )
        }

      case Command.InsertChild(parent, index, child) =>
        for {
          target <- tree.containerNode(parent)
          _      <- tree.node(child)
          _      <- Either.cond(!tree.isInside(child, parent), (), ReferenceError.Cycle(parent, child))
          _      <- tree.free(child)
          _      <- checkIndex(parent, index, target.children.length, target.children.length + 1)
        } yield tree
          .put(parent, target.withChildren(target.children.patch(index.value, Vector(child), 0)))
          .copy(parents = tree.parents.updated(child, parent))

      case Command.MoveChild(parent, from, to) =>
        for {
          target <- tree.containerNode(parent)
          _      <- checkIndex(parent, from, target.children.length, target.children.length)
          _      <- checkIndex(parent, to, target.children.length, target.children.length)
        } yield {
          val moved = target.children.slice(from.value, from.value + 1)
          val rest  = target.children.patch(from.value, Vector.empty, 1)
          tree.put(parent, target.withChildren(rest.patch(to.value, moved, 0)))
        }

      case Command.RemoveChild(parent, child) =>
        for {
          target <- tree.containerNode(parent)
          _      <- tree.node(child)
          _      <- Either.cond(target.children.contains(child), (), ReferenceError.NotAChild(parent, child))
        } yield tree
          .put(parent, target.withChildren(target.children.filterNot(_ === child)))
          .copy(parents = tree.parents - child)

      case Command.SetText(id, text) =>
        tree.node(id).flatMap {
          case ReferenceNode.Text(_) => tree.put(id, ReferenceNode.Text(text)).asRight
          case ReferenceNode.Div(_, _, _, _) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
               ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.VirtualList(_, _, _, _, _) |
               ReferenceNode.Canvas(_, _, _, _) =>
            ReferenceError.WrongKind(id, NodeKind.Text).asLeft
        }

      case Command.SetStyle(id, state, properties) =>
        tree.changeFrame(id)(
          _.changeStyle(state)(_ ++ properties.map(property => property.name -> property))
        )

      case Command.ClearStyle(id, state, names) => tree.changeFrame(id)(_.changeStyle(state)(_ -- names))

      case Command.SetListeners(id, events) => tree.changeFrame(id)(_.copy(listeners = events))

      case Command.SetFocusability(id, focusability) => tree.changeFrame(id)(_.copy(focusability = focusability))

      case Command.SetActions(id, actions) =>
        tree.frameOf(id).map { _ =>
          val changed = if (actions.isEmpty) tree.actions - id else tree.actions.updated(id, actions)
          tree.copy(actions = changed)
        }

      case Command.SetLayer(id, layer) =>
        tree.node(id).flatMap {
          case ReferenceNode.Div(_, _, _, _) => tree.changePresentation(id)(_.copy(layer = layer)).asRight
          case ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
               ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.VirtualList(_, _, _, _, _) |
               ReferenceNode.Canvas(_, _, _, _) =>
            ReferenceError.WrongKind(id, NodeKind.Div).asLeft
        }

      case Command.SetDrawing(id, paints) =>
        tree.node(id).flatMap {
          case ReferenceNode.Canvas(styles, listeners, focusability, _) =>
            tree.put(id, ReferenceNode.Canvas(styles, listeners, focusability, paints)).asRight
          case ReferenceNode.Div(_, _, _, _) | ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) |
               ReferenceNode.Svg(_, _, _, _) | ReferenceNode.TextField(_, _, _, _, _) |
               ReferenceNode.VirtualList(_, _, _, _, _) =>
            ReferenceError.WrongKind(id, NodeKind.Canvas).asLeft
        }

      case Command.SetDragDrop(id, drag, drops) =>
        tree.frameOf(id).map(_ => tree.changePresentation(id)(_.copy(drag = drag, drops = drops)))

      case Command.SetTransition(id, transition) =>
        tree.frameOf(id).map(_ => tree.changePresentation(id)(_.copy(transition = transition)))

      case Command.SetAnimation(id, animation) =>
        tree.frameOf(id).map(_ => tree.changePresentation(id)(_.copy(animation = animation)))

      case Command.SetKeyBindings(bindings) => tree.copy(keyBindings = bindings).asRight
      case Command.SetMenus(menus) => tree.copy(menus = menus).asRight

      // The focus is not a part of the tree, because the Tab key and a click change it with no command.
      case Command.FocusNode(id) =>
        tree.frameOf(id).flatMap { frame =>
          Either.cond(frame.focusability =!= Focusability.NotFocusable, tree, ReferenceError.NotFocusable(id))
        }

      case Command.SetImage(id, image) =>
        tree.node(id).flatMap {
          case ReferenceNode.Img(styles, listeners, focusability, _, imageStyle) =>
            tree
              .image(image)
              .map(_ => tree.put(id, ReferenceNode.Img(styles, listeners, focusability, image.some, imageStyle)))
          case ReferenceNode.Svg(styles, listeners, focusability, _) =>
            tree.image(image).flatMap {
              case ImageSource.Bytes(ImageFormat.Svg, _) =>
                tree.put(id, ReferenceNode.Svg(styles, listeners, focusability, image.some)).asRight
              case ImageSource.Bytes(_, _) | ImageSource.Uri(_) => ReferenceError.NotSvg(image).asLeft
            }
          case ReferenceNode.Div(_, _, _, _) | ReferenceNode.Text(_) | ReferenceNode.TextField(_, _, _, _, _) |
               ReferenceNode.VirtualList(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _) =>
            ReferenceError.WrongKind(id, NodeKind.Img).asLeft
        }

      case Command.SetImageStyle(id, style) =>
        tree.node(id).flatMap {
          case ReferenceNode.Img(styles, listeners, focusability, image, _) =>
            tree.put(id, ReferenceNode.Img(styles, listeners, focusability, image, style)).asRight
          case ReferenceNode.Div(_, _, _, _) | ReferenceNode.Text(_) | ReferenceNode.Svg(_, _, _, _) |
               ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.VirtualList(_, _, _, _, _) |
               ReferenceNode.Canvas(_, _, _, _) =>
            ReferenceError.WrongKind(id, NodeKind.Img).asLeft
        }

      case Command.SetFieldText(id, revision, update, text) =>
        tree.fieldNode(id).map { field =>
          tree.put(id, field.copy(text = FieldText(revision, update, text)))
        }

      case Command.SetPlaceholder(id, text) =>
        tree.fieldNode(id).map(field => tree.put(id, field.copy(placeholder = text)))

      case Command.SetRows(id, count, height, indexes) =>
        tree.listNode(id).flatMap { list =>
          val fits     = indexes.isEmpty || indexes.length === list.children.length
          val ascends  = indexes.zip(indexes.drop(1)).forall { case (a, b) => a.value < b.value }
          val isInList = indexes.lastOption.forall(_.value < count.value)
          Either.cond(
            fits && ascends && isInList,
            tree.put(id, list.copy(rows = ReferenceRows(count, height, indexes))),
            ReferenceError.WrongRows(id),
          )
        }

      // The clipboard and the file dialogs are not a part of the tree.
      case Command.WriteClipboard(_) | Command.ReadClipboard(_) | Command.ChoosePaths(_, _, _) |
           Command.ChooseSavePath(_, _) =>
        tree.asRight

      case Command.AddImage(id, source) =>
        Either.cond(
          !tree.images.contains(id),
          tree.copy(images = tree.images.updated(id, source)),
          ReferenceError.DuplicateImage(id),
        )

      case Command.RemoveImage(id) => tree.image(id).map(_ => tree.copy(images = tree.images - id))

      case Command.OpenWindow(id, role, options, root) =>
        for {
          _ <- tree.node(root)
          _ <- tree.free(root)
          _ <- Either.cond(!tree.windows.contains(id), (), ReferenceError.DuplicateWindow(id))
        } yield tree.copy(windows = tree.windows.updated(id, ReferenceWindow(role, options, root)))

      case Command.CloseWindow(id) =>
        tree.window(id).map(_ => tree.copy(windows = tree.windows - id))

      case Command.SetWindowTitle(id, title) =>
        tree.window(id).map { window =>
          tree.copy(windows = tree.windows.updated(id, window.copy(options = window.options.copy(title = title))))
        }

      case Command.BringWindowToFront(id) => tree.window(id).map(_ => tree)

      case Command.Quit => tree.copy(app = AppState.Quit).asRight

      case Command.SetCloseQuestion(question) => tree.copy(closeQuestion = question.some).asRight

      case Command.ClearCloseQuestion => tree.copy(closeQuestion = none[CloseQuestion]).asRight

      case Command.AskBeforeQuit => Either.cond(tree.closeQuestion.isDefined, tree, ReferenceError.NoCloseQuestion)
    }

    /** The commands that make this tree from an empty one, in one fixed order. The retained tree of the Rust shim has
      * the same function, so a test compares the 2 trees with it. An image of a node that is gone does not show in them.
      */
    def toCommands: List[Command] = {
      val nodes    = tree.nodes.toList.sortBy { case (id, _) => id.value }
      val images   = tree.images.toList.sortBy { case (id, _) => id.value }.map {
        case (id, source) => Command.AddImage(id, source)
      }
      val content  = nodes.flatMap {
        case (id, ReferenceNode.Text(text)) => List(Command.CreateNode(id, NodeKind.Text), Command.SetText(id, text))
        case (id, ReferenceNode.Div(styles, listeners, focusability, _)) =>
          Command.CreateNode(id, NodeKind.Div) :: tree.frameCommands(id, Frame(styles, listeners, focusability))
        case (id, ReferenceNode.VirtualList(styles, listeners, focusability, _, _)) =>
          Command.CreateNode(id, NodeKind.VirtualList) :: tree.frameCommands(id, Frame(styles, listeners, focusability))
        case (id, ReferenceNode.Canvas(styles, listeners, focusability, drawing)) =>
          val paints = if (drawing.isEmpty) List.empty else List(Command.SetDrawing(id, drawing))
          Command.CreateNode(id, NodeKind.Canvas) ::
            tree.frameCommands(id, Frame(styles, listeners, focusability)) ::: paints
        case (id, ReferenceNode.Img(styles, listeners, focusability, image, imageStyle)) =>
          val style = if (imageStyle === ImageStyle.default) List.empty else List(Command.SetImageStyle(id, imageStyle))
          Command.CreateNode(id, NodeKind.Img) ::
            tree.frameCommands(id, Frame(styles, listeners, focusability)) ::: tree.setImage(id, image) ::: style
        case (id, ReferenceNode.Svg(styles, listeners, focusability, image)) =>
          Command.CreateNode(id, NodeKind.Svg) ::
            tree.frameCommands(id, Frame(styles, listeners, focusability)) ::: tree.setImage(id, image)
        case (id, ReferenceNode.TextField(styles, listeners, focusability, text, placeholder)) =>
          Command
            .CreateNode(id, NodeKind.TextField) :: tree.frameCommands(id, Frame(styles, listeners, focusability)) :::
            List(
              Command.SetFieldText(id, text.revision, text.update, text.text),
              Command.SetPlaceholder(id, placeholder)
            )
      }
      val children = nodes.flatMap {
        case (parent, _) =>
          tree.childrenOf(parent).toList.zipWithIndex.map {
            case (child, index) => Command.InsertChild(parent, ChildIndex.unsafeFrom(index), child)
          }
      }
      val rows     = nodes.collect {
        case (id, ReferenceNode.VirtualList(_, _, _, _, ReferenceRows(count, height, indexes))) =>
          Command.SetRows(id, count, height, indexes)
      }
      val windows  = tree.windows.toList.sortBy { case (id, _) => id.value }.map {
        case (id, ReferenceWindow(role, options, root)) => Command.OpenWindow(id, role, options, root)
      }
      val question = tree.closeQuestion.map(Command.SetCloseQuestion(_)).toList
      val quit     = tree.app match {
        case AppState.Open => List.empty
        case AppState.Quit => List(Command.Quit)
      }
      val bindings = if (tree.keyBindings.isEmpty) List.empty else List(Command.SetKeyBindings(tree.keyBindings))
      val menus    = if (tree.menus.isEmpty) List.empty else List(Command.SetMenus(tree.menus))
      images ::: content ::: children ::: rows ::: windows ::: question ::: bindings ::: menus ::: quit
    }

    private def frameCommands(id: NodeId, frame: Frame): List[Command] =
      frame.commandsOf(id) ::: tree.actions.get(id).map(Command.SetActions(id, _)).toList ::: tree
        .presentations
        .get(id)
        .toList
        .flatMap {
          case ReferencePresentation(layer, transition, animation, drag, drops) =>
            List(
              Option.when(layer =!= Layer.InLayout)(Command.SetLayer(id, layer)),
              Option.when(drag.isDefined || drops.nonEmpty)(Command.SetDragDrop(id, drag, drops)),
              transition.map(value => Command.SetTransition(id, value.some)),
              animation.map(value => Command.SetAnimation(id, value.some)),
            ).flatten
        }

    private def changePresentation(id: NodeId)(
      change: ReferencePresentation => ReferencePresentation
    ): ReferenceTree = {
      val changed = change(tree.presentations.getOrElse(id, ReferencePresentation.default))
      tree.copy(presentations =
        if (changed === ReferencePresentation.default) tree.presentations - id
        else tree.presentations.updated(id, changed)
      )
    }

    private def put(id: NodeId, node: ReferenceNode): ReferenceTree = tree.copy(nodes = tree.nodes.updated(id, node))

    private def node(id: NodeId): Applied[ReferenceNode] =
      tree.nodes.get(id).toRight(ReferenceError.UnknownNode(id))

    /** A node that can have children. */
    private def containerNode(id: NodeId): Applied[Container] = tree.node(id).flatMap {
      case div @ ReferenceNode.Div(_, _, _, children) =>
        Container(children, next => ReferenceNode.Div(div.styles, div.listeners, div.focusability, next)).asRight
      case list @ ReferenceNode.VirtualList(_, _, _, children, _) =>
        // The rows have no index after a change of the children.
        Container(children, next => list.copy(children = next, rows = list.rows.copy(indexes = List.empty))).asRight
      case ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
           ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _) =>
        ReferenceError.WrongKind(id, NodeKind.Div).asLeft
    }

    private def listNode(id: NodeId): Applied[ReferenceNode.VirtualList] = tree.node(id).flatMap {
      case list @ ReferenceNode.VirtualList(_, _, _, _, _) => list.asRight
      case ReferenceNode.Div(_, _, _, _) | ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) |
           ReferenceNode.Svg(_, _, _, _) | ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _) =>
        ReferenceError.WrongKind(id, NodeKind.VirtualList).asLeft
    }

    private def fieldNode(id: NodeId): Applied[ReferenceNode.TextField] = tree.node(id).flatMap {
      case field @ ReferenceNode.TextField(_, _, _, _, _) => field.asRight
      case ReferenceNode.Div(_, _, _, _) | ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) |
           ReferenceNode.Svg(_, _, _, _) | ReferenceNode.VirtualList(_, _, _, _, _) |
           ReferenceNode.Canvas(_, _, _, _) =>
        ReferenceError.WrongKind(id, NodeKind.TextField).asLeft
    }

    private def frameOf(id: NodeId): Applied[Frame] = tree.node(id).flatMap {
      case ReferenceNode.Div(styles, listeners, focusability, _) => Frame(styles, listeners, focusability).asRight
      case ReferenceNode.Img(styles, listeners, focusability, _, _) => Frame(styles, listeners, focusability).asRight
      case ReferenceNode.Svg(styles, listeners, focusability, _) => Frame(styles, listeners, focusability).asRight
      case ReferenceNode.TextField(styles, listeners, focusability, _, _) =>
        Frame(styles, listeners, focusability).asRight
      case ReferenceNode.VirtualList(styles, listeners, focusability, _, _) =>
        Frame(styles, listeners, focusability).asRight
      case ReferenceNode.Canvas(styles, listeners, focusability, _) => Frame(styles, listeners, focusability).asRight
      case ReferenceNode.Text(_) => ReferenceError.WrongKind(id, NodeKind.Div).asLeft
    }

    private def changeFrame(id: NodeId)(change: Frame => Frame): Applied[ReferenceTree] =
      for {
        frame <- tree.frameOf(id).map(change)
        node  <- tree.node(id)
      } yield tree.put(
        id,
        node match {
          case ReferenceNode.Div(_, _, _, children) =>
            ReferenceNode.Div(frame.styles, frame.listeners, frame.focusability, children)
          case ReferenceNode.Img(_, _, _, image, imageStyle) =>
            ReferenceNode.Img(frame.styles, frame.listeners, frame.focusability, image, imageStyle)
          case ReferenceNode.Svg(_, _, _, image) =>
            ReferenceNode.Svg(frame.styles, frame.listeners, frame.focusability, image)
          case ReferenceNode.TextField(_, _, _, text, placeholder) =>
            ReferenceNode.TextField(frame.styles, frame.listeners, frame.focusability, text, placeholder)
          case ReferenceNode.VirtualList(_, _, _, children, rows) =>
            ReferenceNode.VirtualList(frame.styles, frame.listeners, frame.focusability, children, rows)
          case ReferenceNode.Canvas(_, _, _, drawing) =>
            ReferenceNode.Canvas(frame.styles, frame.listeners, frame.focusability, drawing)
          case ReferenceNode.Text(_) => node
        },
      )

    private def image(id: ImageId): Applied[ImageSource] =
      tree.images.get(id).toRight(ReferenceError.UnknownImage(id))

    private def setImage(id: NodeId, image: Option[ImageId]): List[Command] =
      image.filter(tree.images.contains).map(Command.SetImage(id, _)).toList

    private def window(id: WindowId): Applied[ReferenceWindow] =
      tree.windows.get(id).toRight(ReferenceError.UnknownWindow(id))

    /** Accepts only a node with no parent that no window shows. */
    private def free(id: NodeId): Applied[Unit] =
      Either.cond(
        !tree.parents.contains(id) && !tree.windows.values.exists(_.root === id),
        (),
        ReferenceError.NodeInUse(id),
      )

    /** If `id` is `ancestor`, or is below it. A node with no children has nothing below it, so a new node needs no walk
      * to the root.
      */
    private def isInside(ancestor: NodeId, id: NodeId): Boolean =
      id === ancestor || (tree.childrenOf(ancestor).nonEmpty && tree.hasAncestor(id, ancestor))

    @tailrec
    private def hasAncestor(id: NodeId, ancestor: NodeId): Boolean = tree.parents.get(id) match {
      case Some(parent) => parent === ancestor || tree.hasAncestor(parent, ancestor)
      case None => false
    }

    private def childrenOf(id: NodeId): Vector[NodeId] = tree.nodes.get(id) match {
      case Some(ReferenceNode.Div(_, _, _, children)) => children
      case Some(ReferenceNode.VirtualList(_, _, _, children, _)) => children
      case Some(
             ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
             ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _)
           ) | None =>
        Vector.empty
    }

    /** The given nodes and all nodes below them. */
    @tailrec
    private def descendants(ids: List[NodeId], found: List[NodeId]): List[NodeId] = ids match {
      case Nil => found
      case id :: rest => tree.descendants(tree.childrenOf(id).toList ::: rest, id :: found)
    }
  }

  extension (frame: Frame) {
    private def style(state: StyleState): Map[StylePropertyName, StyleProperty] =
      frame.styles.getOrElse(state, Map.empty)

    private def changeStyle(state: StyleState)(
      change: Map[StylePropertyName, StyleProperty] => Map[StylePropertyName, StyleProperty]
    ): Frame = {
      val style = change(frame.style(state))
      frame.copy(styles = if (style.isEmpty) frame.styles - state else frame.styles.updated(state, style))
    }

    private def commandsOf(id: NodeId): List[Command] = {
      val styles = StyleState
        .values
        .toList
        .filter(state => state === StyleState.Base || frame.styles.contains(state))
        .map(state => Command.SetStyle(id, state, frame.style(state).values.toList.sortBy(_.name.ordinal)))
      val focus  = frame.focusability match {
        case Focusability.NotFocusable => List.empty
        case Focusability.Focusable | Focusability.TabStop(_) => List(Command.SetFocusability(id, frame.focusability))
      }
      styles ::: Command.SetListeners(id, frame.listeners) :: focus
    }
  }

  private def checkIndex(parent: NodeId, index: ChildIndex, size: Int, limit: Int): Applied[Unit] =
    Either.cond(index.value < limit, (), ReferenceError.IndexOutOfRange(parent, index, size))

}
