package gpui4s.testkit

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.{CloseQuestion, Focusability, Pixels, WindowOptions}
import gpui4s.protocol.*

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
}

final case class ReferenceWindow(title: String, width: Pixels, height: Pixels, root: NodeId) derives Eq, Show

/** The state of an app. */
enum AppState derives Eq, Show {
  case Open
  case Quit
}

/** The retained tree of a backend as immutable data. It shows what each command means, and the tree of the Rust shim
  * must do the same.
  *
  * @param parents       the parent of each node that has one
  * @param closeQuestion what a person gets before a close. `None` means that a close needs no question
  */
final case class ReferenceTree(
  nodes: Map[NodeId, ReferenceNode],
  parents: Map[NodeId, NodeId],
  windows: Map[WindowId, ReferenceWindow],
  closeQuestion: Option[CloseQuestion],
  app: AppState,
)
object ReferenceTree {

  type Applied[A] = Either[ReferenceError, A]

  val empty: ReferenceTree = ReferenceTree(Map.empty, Map.empty, Map.empty, none[CloseQuestion], AppState.Open)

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
        }
        Either.cond(!tree.nodes.contains(id), tree.put(id, node), ReferenceError.DuplicateNode(id))

      case Command.RemoveNode(id) =>
        tree.node(id).flatMap(_ => tree.free(id)).map { _ =>
          val gone = tree.descendants(List(id), List.empty)
          tree.copy(nodes = tree.nodes -- gone, parents = tree.parents -- gone)
        }

      case Command.InsertChild(parent, index, child) =>
        for {
          target <- tree.divNode(parent)
          _      <- tree.node(child)
          _      <- Either.cond(!tree.isInside(child, parent), (), ReferenceError.Cycle(parent, child))
          _      <- tree.free(child)
          _      <- checkIndex(parent, index, target.children.length, target.children.length + 1)
        } yield tree
          .put(parent, target.withChildren(target.children.patch(index.value, Vector(child), 0)))
          .copy(parents = tree.parents.updated(child, parent))

      case Command.MoveChild(parent, from, to) =>
        for {
          target <- tree.divNode(parent)
          _      <- checkIndex(parent, from, target.children.length, target.children.length)
          _      <- checkIndex(parent, to, target.children.length, target.children.length)
        } yield {
          val moved = target.children.slice(from.value, from.value + 1)
          val rest  = target.children.patch(from.value, Vector.empty, 1)
          tree.put(parent, target.withChildren(rest.patch(to.value, moved, 0)))
        }

      case Command.RemoveChild(parent, child) =>
        for {
          target <- tree.divNode(parent)
          _      <- tree.node(child)
          _      <- Either.cond(target.children.contains(child), (), ReferenceError.NotAChild(parent, child))
        } yield tree
          .put(parent, target.withChildren(target.children.filterNot(_ === child)))
          .copy(parents = tree.parents - child)

      case Command.SetText(id, text) =>
        tree.node(id).flatMap {
          case ReferenceNode.Text(_) => tree.put(id, ReferenceNode.Text(text)).asRight
          case ReferenceNode.Div(_, _, _, _) => ReferenceError.WrongKind(id, NodeKind.Text).asLeft
        }

      case Command.SetStyle(id, state, properties) =>
        tree
          .divNode(id)
          .map { div =>
            tree.put(
              id,
              div.withStyle(state, div.style(state) ++ properties.map(property => property.name -> property))
            )
          }

      case Command.ClearStyle(id, state, names) =>
        tree.divNode(id).map(div => tree.put(id, div.withStyle(state, div.style(state) -- names)))

      case Command.SetListeners(id, events) =>
        tree.divNode(id).map(div => tree.put(id, ReferenceNode.Div(div.styles, events, div.focusability, div.children)))

      case Command.SetFocusability(id, focusability) =>
        tree
          .divNode(id)
          .map(div => tree.put(id, ReferenceNode.Div(div.styles, div.listeners, focusability, div.children)))

      // The focus is not a part of the tree, because the Tab key and a click change it with no command.
      case Command.FocusNode(id) =>
        tree.divNode(id).flatMap { div =>
          Either.cond(div.focusability =!= Focusability.NotFocusable, tree, ReferenceError.NotFocusable(id))
        }

      case Command.OpenWindow(id, WindowOptions(title, width, height), root) =>
        for {
          _ <- tree.node(root)
          _ <- tree.free(root)
          _ <- Either.cond(!tree.windows.contains(id), (), ReferenceError.DuplicateWindow(id))
        } yield tree.copy(windows = tree.windows.updated(id, ReferenceWindow(title, width, height, root)))

      case Command.CloseWindow(id) =>
        tree.window(id).map(_ => tree.copy(windows = tree.windows - id))

      case Command.SetWindowTitle(id, title) =>
        tree.window(id).map(window => tree.copy(windows = tree.windows.updated(id, window.copy(title = title))))

      case Command.Quit => tree.copy(app = AppState.Quit).asRight

      case Command.SetCloseQuestion(question) => tree.copy(closeQuestion = question.some).asRight

      case Command.ClearCloseQuestion => tree.copy(closeQuestion = none[CloseQuestion]).asRight

      case Command.AskBeforeQuit => Either.cond(tree.closeQuestion.isDefined, tree, ReferenceError.NoCloseQuestion)
    }

    /** The commands that make this tree from an empty one, in one fixed order. The retained tree of the Rust shim has
      * the same function, so a test compares the 2 trees with it.
      */
    def toCommands: List[Command] = {
      val nodes    = tree.nodes.toList.sortBy { case (id, _) => id.value }
      val content  = nodes.flatMap {
        case (id, ReferenceNode.Text(text)) => List(Command.CreateNode(id, NodeKind.Text), Command.SetText(id, text))
        case (id, div @ ReferenceNode.Div(_, listeners, focusability, _)) =>
          val styles = StyleState
            .values
            .toList
            .filter(state => state === StyleState.Base || div.styles.contains(state))
            .map(state => Command.SetStyle(id, state, div.style(state).values.toList.sortBy(_.name.ordinal)))
          val focus  = focusability match {
            case Focusability.NotFocusable => List.empty
            case Focusability.Focusable | Focusability.TabStop(_) => List(Command.SetFocusability(id, focusability))
          }
          Command.CreateNode(id, NodeKind.Div) :: styles ::: Command.SetListeners(id, listeners) :: focus
      }
      val children = nodes.flatMap {
        case (parent, _) =>
          tree.childrenOf(parent).toList.zipWithIndex.map {
            case (child, index) => Command.InsertChild(parent, ChildIndex.unsafeFrom(index), child)
          }
      }
      val windows  = tree.windows.toList.sortBy { case (id, _) => id.value }.map {
        case (id, ReferenceWindow(title, width, height, root)) =>
          Command.OpenWindow(id, WindowOptions(title, width, height), root)
      }
      val question = tree.closeQuestion.map(Command.SetCloseQuestion(_)).toList
      val quit     = tree.app match {
        case AppState.Open => List.empty
        case AppState.Quit => List(Command.Quit)
      }
      content ::: children ::: windows ::: question ::: quit
    }

    private def put(id: NodeId, node: ReferenceNode): ReferenceTree = tree.copy(nodes = tree.nodes.updated(id, node))

    private def node(id: NodeId): Applied[ReferenceNode] =
      tree.nodes.get(id).toRight(ReferenceError.UnknownNode(id))

    private def divNode(id: NodeId): Applied[ReferenceNode.Div] = tree.node(id).flatMap {
      case div @ ReferenceNode.Div(_, _, _, _) => div.asRight
      case ReferenceNode.Text(_) => ReferenceError.WrongKind(id, NodeKind.Div).asLeft
    }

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
      case Some(ReferenceNode.Text(_)) | None => Vector.empty
    }

    /** The given nodes and all nodes below them. */
    @tailrec
    private def descendants(ids: List[NodeId], found: List[NodeId]): List[NodeId] = ids match {
      case Nil => found
      case id :: rest => tree.descendants(tree.childrenOf(id).toList ::: rest, id :: found)
    }
  }

  extension (div: ReferenceNode.Div) {
    private def withChildren(children: Vector[NodeId]): ReferenceNode =
      ReferenceNode.Div(div.styles, div.listeners, div.focusability, children)

    private def style(state: StyleState): Map[StylePropertyName, StyleProperty] =
      div.styles.getOrElse(state, Map.empty)

    private def withStyle(state: StyleState, style: Map[StylePropertyName, StyleProperty]): ReferenceNode = {
      val styles = if (style.isEmpty) div.styles - state else div.styles.updated(state, style)
      ReferenceNode.Div(styles, div.listeners, div.focusability, div.children)
    }
  }

  private def checkIndex(parent: NodeId, index: ChildIndex, size: Int, limit: Int): Applied[Unit] =
    Either.cond(index.value < limit, (), ReferenceError.IndexOutOfRange(parent, index, size))

}
