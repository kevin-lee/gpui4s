package gpui4s.testkit

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.{Backend, BackendError, FileAccess, FileSaving}

import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec
import scala.concurrent.{Future, Promise}

/** The buttons of the question before a close. */
enum CloseAnswer derives Eq, Show {
  case Wait
  case QuitNow
}

/** A file dialog that waits for an answer. */
enum FileDialog derives Eq, Show {
  case OpenFiles(id: RequestId, options: OpenOptions)
  case OpenFolders(id: RequestId, options: OpenOptions)
  case SaveFile(id: RequestId, options: SaveOptions)

  private[testkit] def request: RequestId = this match {
    case OpenFiles(id, _) => id
    case OpenFolders(id, _) => id
    case SaveFile(id, _) => id
  }
}

/** A file that `Cmd.readFile` or `Cmd.readFilePart` reads now. */
final case class FileRead(file: PickedFile, range: ReadRange) derives Eq, Show

/** A file that `Cmd.saveFile` writes now. */
final case class FileWrite(path: FilePath, content: FileContent) derives Eq, Show

/** A backend that keeps a [[ReferenceTree]] in place of a window. A test sends events to it and reads the tree.
  * The commands and the events go through the codecs, as in a real backend.
  *
  * `start` returns at once, as on the web. It sends no event by itself, so a test sends `Event.WindowOpened`.
  * It also does not call `onWake` by itself. A test waits for [[nextWake]] and then calls [[runWake]], so the test selects
  * the thread and the time. The calls of `send` and `runWake` must not overlap, because they take the place of the User
  * Interface (UI) thread.
  *
  * [[clickClose]] and [[answer]] do what a person does to close the app. They follow the rules of the Rust shim.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class ReferenceBackend private (
  state: AtomicReference[ReferenceBackend.State],
  wakeSignal: AtomicReference[Promise[Unit]],
  override val missing: Set[PlatformFeature],
  saves: ReferenceBackend.Saves,
) extends Backend {

  override def protocolVersion: Int = ProtocolVersion.Current

  override def start(config: Array[Byte], callbacks: Backend.Callbacks): Either[BackendError, Unit] =
    state.get.callbacks match {
      case Some(_) => BackendError.AlreadyStarted.asLeft
      case None =>
        apply(config).map { _ =>
          val _ = state.updateAndGet(_.copy(callbacks = callbacks.some))
        }
    }

  override def apply(batch: Array[Byte]): Either[BackendError, Unit] =
    state.get.tree.applyBatch(batch) match {
      case Right(tree) =>
        state.updateAndGet { current =>
          current.copy(
            tree = tree,
            batches = current.batches + 1,
            openQuestion = ReferenceBackend.questionAfter(batch, tree, current.openQuestion),
            focused = current.focused ::: ReferenceBackend.focusedBy(batch),
            fields = ReferenceBackend.fieldsAfter(batch, current.fields),
            clipboard = ReferenceBackend.clipboardAfter(batch, current.clipboard),
            dialogs = current.dialogs ::: ReferenceBackend.dialogsOf(batch),
            broughtToFront = current.broughtToFront ::: ReferenceBackend.broughtBy(batch),
          )
        }
        ().asRight
      case Left(error) => BackendError.BatchRejected(error.message).asLeft
    }

  override def wake(): Unit = state.get.callbacks.foreach { _ =>
    val _ = wakeSignal.get.trySuccess(())
  }

  /** It is complete when a thread called `wake` and [[runWake]] did not handle it yet. */
  def nextWake: Future[Unit] = wakeSignal.get.future

  /** Calls `onWake` on the calling thread when a wake waits. It gives `false` when no wake waits.
    *
    * It makes the new signal before it calls `onWake`. So a wake that comes in that time is not lost.
    */
  def runWake(): Boolean =
    if (wakeSignal.get.isCompleted) {
      wakeSignal.set(Promise[Unit]())
      state.get.callbacks.foreach(_.onWake())
      true
    } else {
      false
    }

  /** Clicks the close button of the main window. With no question, it closes the window and sends `WindowClosed`. Else the
    * window stays open and the question shows, one time only.
    */
  def clickClose(): Unit = state.get.tree.closeQuestion match {
    case Some(question) =>
      val _ = state.updateAndGet(current => current.copy(openQuestion = current.openQuestion.orElse(question.some)))
    case None =>
      send(
        tree.windows.collect { case (id, window) if window.role === WindowRole.Main => Event.WindowClosed(id) }.toList
      )
  }

  /** Clicks the close button of an extra window. The window stays open until the app closes it. */
  def clickCloseOf(window: WindowId): Unit = send(List(Event.WindowCloseRequested(window)))

  /** The open windows, the main one first. */
  def windows: List[(WindowId, ReferenceWindow)] = tree.windows.toList.sortBy { case (id, _) => id.value }

  /** The windows that `Cmd.bringToFront` and `Cmd.bringMainToFront` put before the others, the first one first. */
  def broughtToFront: List[WindowId] = state.get.broughtToFront

  /** The question that waits for an answer. It stays open when the work ends before the answer. */
  def openQuestion: Option[CloseQuestion] = state.get.openQuestion

  /** Selects a button of the open question. It does nothing when no question is open. */
  def answer(answer: CloseAnswer): Unit = state.getAndUpdate(_.copy(openQuestion = none)).openQuestion.foreach { _ =>
    answer match {
      case CloseAnswer.Wait => send(List(Event.CloseDelayed))
      case CloseAnswer.QuitNow => closeWindows()
    }
  }

  private def closeWindows(): Unit =
    send(state.get.tree.windows.keys.toList.sortBy(_.value).map(Event.WindowClosed(_)))

  def tree: ReferenceTree = state.get.tree

  /** The number of batches that the backend accepted, with the one of `start`. */
  def batches: Int = state.get.batches

  /** The nodes that got the focus from `Cmd.focus`, the first one first. The backend sends no event for them, so a test
    * sends `Event.Focus` itself.
    */
  def focused: List[NodeId] = state.get.focused

  /** Changes the text of a text field, as a person does, and sends `Event.TextChanged`. */
  def typeText(node: NodeId, text: String): Unit = {
    val fields = state.updateAndGet { current =>
      val (revision, _) = current.fields.getOrElse(node, (TextRevision(0L), ""))
      current.copy(fields = current.fields.updated(node, (TextRevision(revision.value + 1L), text)))
    }.fields
    fields.get(node).foreach { case (revision, text) => send(List(Event.TextChanged(node, revision, text))) }
  }

  /** The text that the window shows in a text field: what the person typed, or a later text of the app. */
  def fieldText(node: NodeId): Option[String] = tree.nodes.get(node).collect {
    case ReferenceNode.TextField(_, _, _, text, _) =>
      state.get.fields.get(node).fold(text.text) { case (_, text) => text }
  }

  /** The text of the last `Cmd.writeClipboard`. */
  def clipboard: Option[String] = state.get.clipboard.text

  /** Answers all waiting `Cmd.readClipboard`, the first one first. */
  def answerClipboard(result: Either[ClipboardError, Option[String]]): Unit = {
    val requests =
      state.getAndUpdate(current => current.copy(clipboard = current.clipboard.copy(requests = List.empty)))
    send(requests.clipboard.requests.map(Event.ClipboardRead(_, result)))
  }

  /** The file dialogs that are open, the first one first. */
  def dialogs: List[FileDialog] = state.get.dialogs

  /** Answers the first open dialog, when it is one for folders or for the place of a new file. `None` cancels it. It does
    * nothing for another dialog, or when no dialog is open.
    */
  def answerDialog(result: Either[FileDialogError, Option[List[FilePath]]]): Unit = closeDialog {
    case FileDialog.OpenFolders(id, _) => Event.PathsChosen(id, result)
    case FileDialog.SaveFile(id, _) => Event.PathsChosen(id, result)
  }

  /** The same as [[answerDialog]] for a dialog for files. */
  def answerFiles(result: Either[FileDialogError, Option[List[PickedFile]]]): Unit = closeDialog {
    case FileDialog.OpenFiles(id, _) => Event.FilesChosen(id, result)
  }

  private def closeDialog(answer: PartialFunction[FileDialog, Event]): Unit =
    dialogs.headOption.flatMap(answer.lift).foreach { event =>
      val _ = state.updateAndGet(current => current.copy(dialogs = current.dialogs.drop(1)))
      send(List(event))
    }

  /** It keeps each read and each write until a test answers it. */
  override val files: FileAccess = new FileAccess {
    override def read(file: PickedFile, range: ReadRange)(onDone: Either[FileReadError, FileContent] => Unit): Unit = {
      val _ =
        state.updateAndGet(current => current.copy(reads = current.reads ::: List((FileRead(file, range), onDone))))
    }

    override val saving: FileSaving = saves match {
      case ReferenceBackend.Saves.WithDialog =>
        FileSaving.ToPath { (path, content, onDone) =>
          val write = FileWrite(path, content)
          val _     = state.updateAndGet(current => current.copy(writes = current.writes ::: List((write, onDone))))
        }
      case ReferenceBackend.Saves.AsDownload =>
        FileSaving.Download { (name, content) =>
          val _ = state.updateAndGet(current => current.copy(downloads = current.downloads ::: List((name, content))))
          ().asRight
        }
    }
  }

  /** The files that the app reads now, the first one first. */
  def reads: List[FileRead] = state.get.reads.map { case (read, _) => read }

  /** Answers the first read. The app gets the result with [[runWake]]. It does nothing when no read waits. */
  def answerRead(result: Either[FileReadError, FileContent]): Unit =
    state.getAndUpdate(current => current.copy(reads = current.reads.drop(1))).reads.headOption.foreach {
      case (_, onDone) => onDone(result)
    }

  /** The files that the app writes now, the first one first. */
  def writes: List[FileWrite] = state.get.writes.map { case (write, _) => write }

  /** Answers the first write, as [[answerRead]] does for a read. */
  def answerWrite(result: Either[FileSaveError, Unit]): Unit =
    state.getAndUpdate(current => current.copy(writes = current.writes.drop(1))).writes.headOption.foreach {
      case (_, onDone) => onDone(result)
    }

  /** The names and the contents of the downloads, the first one first. */
  def downloads: List[(String, FileContent)] = state.get.downloads

  /** Asks for the rows of a virtual list, as the shim does while it draws. The runtime answers before this function
    * returns.
    *
    * @param used the nodes of the rows that a person used, which are children of the list
    */
  def needRows(list: NodeId, first: Int, count: Int, used: List[NodeId]): Unit = {
    val request = Event.RowsNeeded(list, RowIndex.unsafeFrom(first), RowCount.unsafeFrom(count), used)
    state.get.callbacks.foreach(_.onRequest(EventCodec.encode(List(request))))
  }

  /** Asks for all rows of each virtual list, as the shim does for a very large window. A row can have a list too. */
  @tailrec
  def needAllRows(): Unit = {
    val short = tree.nodes.collectFirst {
      case (id, ReferenceNode.VirtualList(_, _, _, children, rows)) if children.lengthIs < rows.count.value => id
    }
    short match {
      case Some(list) =>
        needRows(list, 0, Int.MaxValue, List.empty)
        needAllRows()
      case None => ()
    }
  }

  /** Gives a canvas a size, and asks for its drawing, as the shim does while it draws. */
  def resizeCanvas(canvas: NodeId, size: CanvasSize): Unit = {
    val request = Event.CanvasResized(canvas, Pixels.unsafeFrom(size.width), Pixels.unsafeFrom(size.height))
    val _       = state.updateAndGet(current => current.copy(sized = current.sized + canvas))
    state.get.callbacks.foreach(_.onRequest(EventCodec.encode(List(request))))
  }

  /** Does what the shim does for the first frame of a very large window: it asks for all rows of the virtual lists, and
    * for the drawing of each canvas that had no size. Each one then has [[TreeShape.DefaultCanvasSize]].
    */
  def drawFrame(): Unit = {
    needAllRows()
    canvases.filterNot(state.get.sized.contains).foreach(resizeCanvas(_, TreeShape.DefaultCanvasSize))
  }

  /** The canvases of the tree. */
  def canvases: List[NodeId] =
    tree.nodes.collect { case (id, ReferenceNode.Canvas(_, _, _, _)) => id }.toList.sortBy(_.value)

  /** What a canvas shows. */
  def drawing(canvas: NodeId): List[Paint] =
    tree.nodes.get(canvas).toList.collect { case ReferenceNode.Canvas(_, _, _, drawing) => drawing }.flatten

  /** The virtual lists of the tree. */
  def lists: List[NodeId] = tree
    .nodes
    .collect { case (id, ReferenceNode.VirtualList(_, _, _, _, _)) => id }
    .toList
    .sortBy(_.value)

  /** The rows of a virtual list that the tree has: the index and the node of each one. */
  def rows(list: NodeId): List[(Int, NodeId)] = tree.nodes.get(list).toList.flatMap {
    case ReferenceNode.VirtualList(_, _, _, children, rows) => rows.indexes.map(_.value).zip(children)
    case ReferenceNode.Div(_, _, _, _) | ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) |
         ReferenceNode.Svg(_, _, _, _) | ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _) =>
      List.empty
  }

  /** Sends events to the runtime as bytes. The runtime handles them before this function returns.
    * It does nothing before the start.
    */
  def send(events: List[Event]): Unit = sendBytes(EventCodec.encode(events))

  def sendBytes(bytes: Array[Byte]): Unit = state.get.callbacks.foreach(_.onEvent(bytes))

  /** What the window shows. It is `None` when the window is not open. */
  def shape(window: WindowId): Option[TreeShape] =
    tree.windows.get(window).flatMap(open => TreeShape.ofReference(tree, open.root))

  /** The nodes that no window shows. The runtime must remove each node that it does not use any more. */
  def unusedNodes: Set[NodeId] =
    tree.nodes.keySet.filter(id => !tree.parents.contains(id) && !tree.windows.values.exists(_.root === id))

}
object ReferenceBackend {

  final private case class State(
    tree: ReferenceTree,
    callbacks: Option[Backend.Callbacks],
    batches: Int,
    openQuestion: Option[CloseQuestion],
    focused: List[NodeId],
    fields: Map[NodeId, (TextRevision, String)],
    clipboard: Clipboard,
    sized: Set[NodeId],
    dialogs: List[FileDialog],
    reads: List[(FileRead, Either[FileReadError, FileContent] => Unit)],
    writes: List[(FileWrite, Either[FileSaveError, Unit] => Unit)],
    downloads: List[(String, FileContent)],
    broughtToFront: List[WindowId],
  )

  private enum Saves {
    case WithDialog
    case AsDownload
  }

  /** @param requests the questions that wait for an answer */
  final private case class Clipboard(text: Option[String], requests: List[RequestId])

  /** The shim ignores a text for an older change. */
  private def fieldsAfter(
    batch: Array[Byte],
    fields: Map[NodeId, (TextRevision, String)],
  ): Map[NodeId, (TextRevision, String)] =
    CommandCodec.decode(batch).toList.flatMap(_.messages).foldLeft(fields) {
      case (fields, Command.SetFieldText(id, revision, _, text)) =>
        val (known, _) = fields.getOrElse(id, (TextRevision(0L), ""))
        if (revision.value >= known.value) fields.updated(id, (known, text)) else fields
      case (fields, _) => fields
    }

  private def clipboardAfter(batch: Array[Byte], clipboard: Clipboard): Clipboard =
    CommandCodec.decode(batch).toList.flatMap(_.messages).foldLeft(clipboard) {
      case (clipboard, Command.WriteClipboard(text)) => clipboard.copy(text = text.some)
      case (clipboard, Command.ReadClipboard(id)) => clipboard.copy(requests = clipboard.requests ::: List(id))
      case (clipboard, _) => clipboard
    }

  private def dialogsOf(batch: Array[Byte]): List[FileDialog] =
    CommandCodec.decode(batch).toList.flatMap(_.messages).collect {
      case Command.ChoosePaths(request, PathKind.Files, options) => FileDialog.OpenFiles(request, options)
      case Command.ChoosePaths(request, PathKind.Folders, options) => FileDialog.OpenFolders(request, options)
      case Command.ChooseSavePath(request, options) => FileDialog.SaveFile(request, options)
    }

  private def broughtBy(batch: Array[Byte]): List[WindowId] =
    CommandCodec.decode(batch).toList.flatMap(_.messages).collect { case Command.BringWindowToFront(id) => id }

  private def focusedBy(batch: Array[Byte]): List[NodeId] =
    CommandCodec.decode(batch).toList.flatMap(_.messages).collect { case Command.FocusNode(id) => id }

  /** `AskBeforeQuit` opens the question, and `Quit` ends the app with its question. */
  private def questionAfter(
    batch: Array[Byte],
    tree: ReferenceTree,
    before: Option[CloseQuestion],
  ): Option[CloseQuestion] = tree.app match {
    case AppState.Quit => none
    case AppState.Open =>
      val asks = CommandCodec.decode(batch).exists(_.messages.contains(Command.AskBeforeQuit))
      before.orElse(if (asks) tree.closeQuestion else none)
  }

  /** A backend with all features, as on the desktop. */
  def create(): ReferenceBackend = without(Set.empty)

  /** A backend as in a browser: it has no menus and only 1 window, and a saved file is a download. */
  def browser(): ReferenceBackend =
    make(Set(PlatformFeature.Menus, PlatformFeature.MoreWindows), Saves.AsDownload)

  /** A backend that does not have these features. */
  def without(missing: Set[PlatformFeature]): ReferenceBackend = make(missing, Saves.WithDialog)

  private def make(missing: Set[PlatformFeature], saves: Saves): ReferenceBackend =
    new ReferenceBackend(
      new AtomicReference(
        State(
          ReferenceTree.empty,
          none,
          0,
          none,
          List.empty,
          Map.empty,
          Clipboard(none, List.empty),
          Set.empty,
          List.empty,
          List.empty,
          List.empty,
          List.empty,
          List.empty,
        )
      ),
      new AtomicReference(Promise[Unit]()),
      missing,
      saves,
    )
}
