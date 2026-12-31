package gpui4s.headless

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.{ImageSource, KeyPress}
import gpui4s.protocol.{EventKind, ImageId, NodeId, WindowId}
import gpui4s.runtime.{BackendError, NativeBackend, StartError, UnsafeRun}
import gpui4s.testkit.{ReferenceNode, TreeShape}
import gpui4s.ui.AppEntry

import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** An app that runs in a GPUI test window. The functions do what a person does, and read what the window shows.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class HeadlessApp private (val started: Either[StartError, Unit], backend: HeadlessBackend) {

  private val selected: AtomicReference[Option[WindowId]] = new AtomicReference(none[WindowId])

  /** Makes a window active, as a click into it does. All later functions are for it. Without a call, they are for the
    * main window. A label can be in each window, and the functions for a label use the first node that has it in the
    * selected window.
    */
  def select(window: WindowId): Either[BackendError, Unit] = {
    selected.set(window.some)
    HeadlessBackend.result(ShimTestC.selectWindow(window.value))
  }

  /** The nodes of the selected window. Before a call of [[select]], it has the nodes of all windows. */
  private def nodes: Map[NodeId, ReferenceNode] = {
    val tree                                         = backend.referenceTree
    @tailrec
    def isBelow(node: NodeId, root: NodeId): Boolean = tree.parents.get(node) match {
      case Some(parent) => isBelow(parent, root)
      case None => node === root
    }
    selected.get.flatMap(tree.windows.get).fold(tree.nodes) { window =>
      tree.nodes.filter { case (id, _) => isBelow(id, window.root) }
    }
  }

  def windowCount: Int = ShimTestC.windowCount()

  /** The window that was active last. */
  def activeWindow: WindowId = WindowId(ShimTestC.activeWindow())

  /** The number of frames that a window drew. */
  def frames(window: WindowId): Int = ShimTestC.frames(window.value).toInt

  /** Clicks the center of the button with this label. */
  def click(label: String): Either[BackendError, Unit] =
    button(label).toRight(BackendError.InvalidArgument).flatMap(clickNode(_))

  def clickNode(node: NodeId): Either[BackendError, Unit] =
    HeadlessBackend.result(ShimTestC.click(node.value))

  /** The first node that listens to clicks and has a text with this label. */
  def button(label: String): Option[NodeId] = {
    val nodes = this.nodes
    nodes
      .toList
      .collect {
        case (id, ReferenceNode.Div(_, listeners, _, children))
             if listeners.contains(EventKind.Click) &&
               children.exists(nodes.get(_).contains(ReferenceNode.Text(label))) =>
          id
      }
      .minByOption(_.value)
  }

  /** The first `div` that has a text with this label as a child. */
  def nodeOf(label: String): Option[NodeId] = {
    val nodes = this.nodes
    nodes
      .toList
      .collect {
        case (id, ReferenceNode.Div(_, _, _, children))
             if children.exists(nodes.get(_).contains(ReferenceNode.Text(label))) =>
          id
      }
      .minByOption(_.value)
  }

  /** The reference tree of the window. */
  def shape: Option[TreeShape] = {
    val tree = backend.referenceTree
    tree.windows.values.headOption.flatMap(window => TreeShape.ofReference(tree, window.root))
  }

  /** The child of a `div` at this place. */
  def childOf(node: NodeId, index: Int): Option[NodeId] = backend.referenceTree.nodes.get(node).flatMap {
    case ReferenceNode.Div(_, _, _, children) => children.lift(index)
    case ReferenceNode.VirtualList(_, _, _, _, _) | ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) |
         ReferenceNode.Svg(_, _, _, _) | ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _) =>
      none
  }

  /** The node around this one. */
  def parentOf(node: NodeId): Option[NodeId] = backend.referenceTree.parents.get(node)

  private def withNode(label: String)(act: Long => Int): Either[BackendError, Unit] =
    nodeOf(label).toRight(BackendError.InvalidArgument).flatMap(node => HeadlessBackend.result(act(node.value)))

  /** Moves the mouse over the node with this label. */
  def moveOver(label: String): Either[BackendError, Unit] = withNode(label)(ShimTestC.moveOver(_))

  def moveTo(x: Float, y: Float): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.moveTo(x, y))

  /** Moves the mouse with the left mouse button down. */
  def dragTo(x: Float, y: Float): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.dragTo(x, y))

  def pressAt(x: Float, y: Float): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.pressAt(x, y))

  def releaseAt(x: Float, y: Float): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.releaseAt(x, y))

  /** Moves the clock of the app forward. The test needs no `sleep` for a tooltip or an animation. */
  def advance(millis: Int): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.advance(millis.toUInt))

  def press(label: String): Either[BackendError, Unit] = withNode(label)(ShimTestC.press(_))

  def release(label: String): Either[BackendError, Unit] = withNode(label)(ShimTestC.release(_))

  /** Scrolls with the mouse over the node with this label. A negative `y` shows what is below. */
  def scroll(label: String, y: Float): Either[BackendError, Unit] = withNode(label)(ShimTestC.scroll(_, y))

  def scrollNode(node: NodeId, y: Float): Either[BackendError, Unit] =
    HeadlessBackend.result(ShimTestC.scroll(node.value, y))

  /** The virtual lists, in the order of their IDs. */
  def virtualLists: List[NodeId] = backend
    .referenceTree
    .nodes
    .toList
    .collect { case (id, ReferenceNode.VirtualList(_, _, _, _, _)) => id }
    .sortBy(_.value)

  /** The rows that a virtual list has now, also outside of the view. */
  def rowNodes(list: NodeId): List[NodeId] = backend.referenceTree.nodes.get(list).toList.flatMap {
    case ReferenceNode.VirtualList(_, _, _, children, _) => children.toList
    case ReferenceNode.Div(_, _, _, _) | ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) |
         ReferenceNode.Svg(_, _, _, _) | ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _) =>
      List.empty
  }

  /** Presses and releases a key, for example `enter` or `shift-tab`. */
  def key(key: String): Either[BackendError, Unit] = keyDown(key, KeyPress.New).flatMap(_ => keyUp(key))

  def keyDown(key: String, press: KeyPress): Either[BackendError, Unit] = {
    val isHeld = press match {
      case KeyPress.New => 0
      case KeyPress.Held => 1
    }
    HeadlessBackend.result(
      NativeBackend.withBytes(key.getBytes(StandardCharsets.UTF_8))(ShimTestC.keyDown(_, _, isHeld))
    )
  }

  def keyUp(key: String): Either[BackendError, Unit] =
    HeadlessBackend.result(NativeBackend.withBytes(key.getBytes(StandardCharsets.UTF_8))(ShimTestC.keyUp(_, _)))

  private def withText(text: String)(act: (Ptr[Byte], CSize) => Int): Either[BackendError, Unit] =
    HeadlessBackend.result(NativeBackend.withBytes(text.getBytes(StandardCharsets.UTF_8))(act))

  /** Types a text into the field with the focus, one character after the other. */
  def typeText(text: String): Either[BackendError, Unit] = withText(text)(ShimTestC.typeText(_, _))

  /** The Input Method Editor (IME) shows a text that is not finished. */
  def compose(text: String): Either[BackendError, Unit] = withText(text)(ShimTestC.compose(_, _))

  /** The IME finishes its text. */
  def commit(text: String): Either[BackendError, Unit] = withText(text)(ShimTestC.commit(_, _))

  /** The text in the clipboard of the test platform. */
  def clipboard: String = NativeBackend.readText(ShimTestC.clipboard(_, _))

  def setClipboard(text: String): Either[BackendError, Unit] = withText(text)(ShimTestC.setClipboard(_, _))

  /** The text field with this placeholder. */
  def fieldNode(placeholder: String): Option[NodeId] = backend
    .referenceTree
    .nodes
    .toList
    .collect { case (id, ReferenceNode.TextField(_, _, _, _, shown)) if shown === placeholder => id }
    .minByOption(_.value)

  /** What the window shows in the text field with this placeholder. */
  def field(placeholder: String): Option[HeadlessApp.Field] = fieldNode(placeholder).flatMap(fieldOf)

  def fieldOf(node: NodeId): Option[HeadlessApp.Field] =
    NativeBackend.readText(ShimTestC.field(node.value, _, _)).split("\n", 4).toList match {
      case anchor :: head :: marked :: text :: Nil =>
        (anchor.toIntOption, head.toIntOption).mapN(HeadlessApp.Field(text, _, _, marked))
      case _ => none
    }

  /** The node that had the focus in the last frame. */
  def focused: Option[NodeId] = Option(ShimTestC.focus()).filter(_ =!= 0L).map(NodeId(_))

  /** The first text inside the node that had the focus in the last frame. */
  def focusedLabel: Option[String] = {
    val nodes                                     = backend.referenceTree.nodes
    @tailrec
    def go(waiting: List[NodeId]): Option[String] = waiting match {
      case Nil => none
      case id :: rest =>
        nodes.get(id) match {
          case Some(ReferenceNode.Text(text)) => text.some
          case Some(ReferenceNode.Div(_, _, _, children)) => go(children.toList ::: rest)
          case Some(ReferenceNode.VirtualList(_, _, _, children, _)) => go(children.toList ::: rest)
          case Some(
                 ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
                 ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _)
               ) | None =>
            go(rest)
        }
    }
    go(focused.toList)
  }

  /** The mouse moves and the scroll events wait for it, as for a frame of a real window. */
  def nextFrame(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.nextFrame())

  /** Where the window shows the node with this label. */
  def bounds(label: String): Option[HeadlessApp.Bounds] = nodeOf(label).flatMap(boundsOf)

  def boundsOf(node: NodeId): Option[HeadlessApp.Bounds] = {
    val out = stackalloc[CFloat](4)
    Option.when(ShimTestC.bounds(node.value, out) === 0)(HeadlessApp.Bounds(out(0), out(1), out(2), out(3)))
  }

  /** The texts of the last frame, from the root down. */
  def drawnTexts: List[String] = HeadlessBackend.drawnTexts

  /** The nodes that show an image, in the order of their IDs. */
  def imageNodes: List[NodeId] = backend
    .referenceTree
    .nodes
    .toList
    .collect {
      case (id, ReferenceNode.Img(_, _, _, _, _)) => id
      case (id, ReferenceNode.Svg(_, _, _, _)) => id
    }
    .sortBy(_.value)

  /** The images that the shim has now. */
  def images: Map[ImageId, ImageSource] = backend.referenceTree.images

  /** The images that the last frame drew. */
  def drawnImages: Set[ImageSource] =
    NativeBackend
      .readText(ShimTestC.drawnImages(_, _))
      .split("\n")
      .toList
      .flatMap(_.toLongOption)
      .flatMap(id => images.get(ImageId(id)))
      .toSet

  /** If GPUI has the decoded pixels of the image. */
  def hasInMemory(image: ImageId): Boolean = ShimTestC.hasImage(image.value) === 1

  /** The number of times that the shim called `onWake`. */
  def wakeCount: Int = ShimTestC.wakeCount().toInt

  /** Waits inside the shim, as a real app does between 2 events, until the window shows the texts.
    * It gives `false` when no wake changes them in 10 seconds.
    */
  @tailrec
  final def awaitTexts(expected: List[String]): Boolean =
    if (drawnTexts === expected) true
    else if (ShimTestC.waitForWakes((wakeCount + 1).toUInt, 10000.toUInt) === 0) awaitTexts(expected)
    else drawnTexts === expected

  /** Drags files from another app to a place in the window, and drops them there. */
  def dropFiles(paths: List[String], x: Float, y: Float): Either[BackendError, Unit] =
    withText(paths.mkString("\n"))(ShimTestC.dragFiles(_, _, x, y))
      .flatMap(_ => HeadlessBackend.result(ShimTestC.dropFiles(x, y)))

  /** The file dialog that waits for an answer. */
  def dialog: Option[HeadlessApp.Dialog] = ShimTestC.dialog() match {
    case 1 => HeadlessApp.Dialog.Open.some
    case 2 => HeadlessApp.Dialog.Save.some
    case _ => none
  }

  /** Selects the paths in the file dialog. An empty list cancels it. */
  def answerDialog(paths: List[String]): Either[BackendError, Unit] =
    withText(paths.mkString("\n"))(ShimTestC.answerDialog(_, _))

  /** The menu items, for example `File > Save [cmd-s] (gray)`. */
  def menuLines: List[String] = NativeBackend.readText(ShimTestC.menus(_, _)).split("\n").toList.filter(_.nonEmpty)

  /** Clicks a menu item, for example `File > Save`. It gives an error for a gray item. */
  def clickMenu(path: String): Either[BackendError, Unit] = withText(path)(ShimTestC.clickMenu(_, _))

  /** Presses a key as macOS does for a key with Command: the window gets it first, and then the menus. It gives `true`
    * when a menu item had the key.
    */
  def keyWithMenus(key: String): Boolean =
    NativeBackend.withBytes(key.getBytes(StandardCharsets.UTF_8))(ShimTestC.keyWithMenus(_, _)) === 1

  def title: String = NativeBackend.readText(ShimTestC.title(_, _))

  /** Clicks the close button. It gives an error when the window stays open. */
  def closeWindow(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.closeWindow())

  /** The message of the question that is open. */
  def question: Option[String] = Option(NativeBackend.readText(ShimTestC.question(_, _))).filter(_.nonEmpty)

  /** Selects a button of the question. */
  def answer(label: String): Either[BackendError, Unit] =
    HeadlessBackend.result(NativeBackend.withBytes(label.getBytes(StandardCharsets.UTF_8))(ShimTestC.answer(_, _)))

  /** Quits as a person does from the Dock. It gives an error when the app stays open. */
  def dockQuit(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.dockQuit())

  /** Waits inside the shim until the app ended. It gives `false` when no wake ends it in 10 seconds. */
  @tailrec
  final def awaitEnd(): Boolean =
    if (hasEnded) true
    else if (ShimTestC.waitForWakes((wakeCount + 1).toUInt, 10000.toUInt) === 0) awaitEnd()
    else hasEnded

  /** Ends the app as GPUI does before the process ends. */
  def quitProcess(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.quit())

  /** If the shim asked the front end to end the event loop. */
  def hasEnded: Boolean = ShimTestC.hasEnded() === 1

  /** The retained tree of the shim is equal to the reference tree. */
  def treesAgree: Boolean = HeadlessBackend.shimTree === HeadlessBackend.treeOf(backend.referenceTree)
}
object HeadlessApp {

  enum Dialog derives Eq, Show {
    case Open
    case Save
  }

  /** In pixels, from the top left corner of the window content. */
  final case class Bounds(x: Float, y: Float, width: Float, height: Float)

  /** The selection goes from `anchor` to the cursor at `head`, in UTF-16 units. `marked` is the text that the Input
    * Method Editor (IME) did not finish.
    */
  final case class Field(text: String, anchor: Int, head: Int, marked: String)

  /** Starts the app, runs the test, and ends the app. */
  def run[F[*]: UnsafeRun, Model, Msg, A](entry: AppEntry[F, Model, Msg])(test: HeadlessApp => A): A = {
    val backend = HeadlessBackend.create()
    val started = entry.runWith(backend)
    try test(new HeadlessApp(started, backend))
    finally {
      val _ = ShimTestC.end()
    }
  }
}
