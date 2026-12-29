package gpui4s.testkit

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.CloseQuestion
import gpui4s.protocol.*
import gpui4s.runtime.{Backend, BackendError}

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{Future, Promise}

/** The buttons of the question before a close. */
enum CloseAnswer derives Eq, Show {
  case Wait
  case QuitNow
}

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

  /** Clicks the close button. With no question, it closes the windows and sends `WindowClosed`. Else the windows stay
    * open and the question shows, one time only.
    */
  def clickClose(): Unit = state.get.tree.closeQuestion match {
    case Some(question) =>
      val _ = state.updateAndGet(current => current.copy(openQuestion = current.openQuestion.orElse(question.some)))
    case None => closeWindows()
  }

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
  )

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

  def create(): ReferenceBackend =
    new ReferenceBackend(
      new AtomicReference(State(ReferenceTree.empty, none, 0, none, List.empty)),
      new AtomicReference(Promise[Unit]()),
    )
}
