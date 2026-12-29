package gpui4s.runtime

import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object ShimStatusSpec extends Properties {

  override def tests: List[Test] = List(
    example("each status of the shim becomes its error", testKnown),
    property("a status that the shim does not have is unknown", testUnknown),
  )

  def testKnown: Result =
    (0 to 7).toList.map(ShimStatus.toResult(_)("the reason")) ==== List(
      Right(()),
      Left(BackendError.Panicked),
      Left(BackendError.CallbacksNotSet),
      Left(BackendError.InvalidArgument),
      Left(BackendError.WindowNotOpened),
      Left(BackendError.AlreadyStarted),
      Left(BackendError.BatchRejected("the reason")),
      Left(BackendError.NotRunning),
    )

  def testUnknown: Property =
    for {
      status <-
        Gen.choice1(Gen.int(Range.linear(8, Int.MaxValue)), Gen.int(Range.linear(-1, Int.MinValue))).log("status")
    } yield ShimStatus.toResult(status)("") ==== Left(BackendError.UnknownStatus(status))

}
