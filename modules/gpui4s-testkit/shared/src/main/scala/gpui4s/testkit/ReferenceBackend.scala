package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.protocol.*
import gpui4s.runtime.{Backend, BackendError}

import java.util.concurrent.atomic.AtomicReference

/** A backend that keeps a [[ReferenceTree]] in place of a window. A test sends events to it and reads the tree.
  * The commands and the events go through the codecs, as in a real backend.
  *
  * `start` returns at once, as on the web. It sends no event by itself, so a test sends `Event.WindowOpened`.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class ReferenceBackend private (state: AtomicReference[ReferenceBackend.State]) extends Backend {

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
        state.updateAndGet(current => current.copy(tree = tree, batches = current.batches + 1))
        ().asRight
      case Left(error) => BackendError.BatchRejected(error.message).asLeft
    }

  def tree: ReferenceTree = state.get.tree

  /** The number of batches that the backend accepted, with the one of `start`. */
  def batches: Int = state.get.batches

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

  final private case class State(tree: ReferenceTree, callbacks: Option[Backend.Callbacks], batches: Int)

  def create(): ReferenceBackend = new ReferenceBackend(new AtomicReference(State(ReferenceTree.empty, none, 0)))
}
