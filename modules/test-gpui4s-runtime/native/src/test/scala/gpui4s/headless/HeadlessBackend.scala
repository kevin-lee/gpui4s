package gpui4s.headless

import gpui4s.core.PlatformFeature
import gpui4s.protocol.CommandCodec
import gpui4s.runtime.{Backend, BackendError, FileAccess, NativeBackend, ShimStatus}
import gpui4s.testkit.{ReferenceBackend, ReferenceTree}

/** The `native/` backend in a GPUI test window. It gives each batch to a [[ReferenceBackend]] too, so a test can find a
  * node in the reference tree, and can compare the 2 trees.
  *
  * One thread must run a whole test, as for a real app.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class HeadlessBackend private (native: NativeBackend, reference: ReferenceBackend) extends Backend {

  override def protocolVersion: Int = native.protocolVersion

  override def missing: Set[PlatformFeature] = native.missing

  override def start(config: Array[Byte], callbacks: Backend.Callbacks): Either[BackendError, Unit] = {
    // The app can send a batch before `native.start` returns, so the reference tree must be ready.
    val _ = reference.start(config, Backend.Callbacks(_ => (), () => (), _ => ()))
    native.start(config, callbacks)
  }

  override def apply(batch: Array[Byte]): Either[BackendError, Unit] = {
    val _ = reference.apply(batch)
    native.apply(batch)
  }

  override def wake(): Unit = native.wake()

  override def files: FileAccess = native.files

  def referenceTree: ReferenceTree = reference.tree
}
object HeadlessBackend {
  def create(): HeadlessBackend =
    new HeadlessBackend(new NativeBackend(ShimTestC.start(_, _)), ReferenceBackend.create())

  def result(status: Int): Either[BackendError, Unit] = ShimStatus.toResult(status)("")

  /** The retained tree of the shim, as the commands that make it. */
  def shimTree: List[Byte] = NativeBackend.readAll(ShimTestC.tree(_, _)).toList

  def treeOf(reference: ReferenceTree): List[Byte] = CommandCodec.encode(reference.toCommands).toList

  def drawnTexts: List[String] =
    NativeBackend.readText(ShimTestC.drawnTexts(_, _)).split("\n").toList.filter(_.nonEmpty)
}
