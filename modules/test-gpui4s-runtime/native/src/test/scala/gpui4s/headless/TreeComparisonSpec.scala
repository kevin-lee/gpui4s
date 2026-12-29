package gpui4s.headless

import cats.syntax.all.*
import gpui4s.protocol.{Command, CommandCodec}
import gpui4s.runtime.{Backend, BackendError}
import gpui4s.testkit.{ReferenceTree, ReferenceTreeSpec}
import hedgehog.*
import hedgehog.runner.*

/** Sends the same random batches to the retained tree of the Rust shim and to [[ReferenceTree]].
  *
  * The files in `protocol-fixtures/trees/` compare the 2 trees for known batches, with no Cargo.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object TreeComparisonSpec extends Properties {

  override def tests: List[Test] = List(
    property("the 2 trees give the same tree or the same error for random batches", testBatches)
      .config(_.copy(testLimit = 500)),
    property("the 2 trees give the same error for a changed batch", testChangedBytes),
  )

  /** Compares the result and the tree after each batch. Each batch starts from the tree of the batch before. */
  private def compare(batches: List[Array[Byte]]): Result = {
    val backend = HeadlessBackend.create()
    val started = backend.start(CommandCodec.encode(List.empty), Backend.Callbacks(_ => (), () => ()))
    try {
      val (_, results) = batches.foldLeft((ReferenceTree.empty, List(started ==== Right(())))) {
        case ((tree, results), batch) =>
          val expected = tree.applyBatch(batch)
          val next     = expected.getOrElse(tree)
          val result   = Result.all(
            List(
              backend.apply(batch) ==== expected.void.leftMap(error => BackendError.BatchRejected(error.message)),
              HeadlessBackend.shimTree ==== HeadlessBackend.treeOf(next),
            )
          )
          (next, result.log(s"batch ${results.length.show}") :: results)
      }
      Result.all(results)
    } finally {
      val _ = ShimTestC.end()
    }
  }

  private def genBatch: Gen[List[Command]] = Gen.list(ReferenceTreeSpec.genCommand, Range.linear(1, 3))

  def testBatches: Property =
    for {
      batches <- Gen.list(genBatch, Range.linear(0, 40)).log("batches")
    } yield compare(batches.map(CommandCodec.encode))

  /** One byte is different, so most batches do not decode. */
  def testChangedBytes: Property =
    for {
      batch <- genBatch.log("batch")
      at    <- Gen.int(Range.constant(0, Int.MaxValue)).log("at")
      byte  <- Gen.byte(Range.constantFrom(0.toByte, Byte.MinValue, Byte.MaxValue)).log("byte")
    } yield {
      val bytes = CommandCodec.encode(batch)
      compare(List(bytes.updated(at % bytes.length, byte)))
    }

}
