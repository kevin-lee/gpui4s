package gpui4s.spike.desktop

import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-20
  */
object ShimErrorSpec extends Properties {

  override def tests: List[Test] = List(
    example("fromStatus(0) is a Right", testOk),
    example("fromStatus gives the error of each known status", testKnownStatuses),
    property("fromStatus gives UnknownStatus for a status that is not from 0 to 4", testUnknownStatus),
    property("the message of UnknownStatus has the status", testUnknownStatusMessage),
    example("each known error has its own message", testMessages),
  )

  def testOk: Result =
    ShimError.fromStatus(0) ==== Right(())

  def testKnownStatuses: Result =
    Result.all(
      List(
        ShimError.fromStatus(1) ==== Left(ShimError.Panicked),
        ShimError.fromStatus(2) ==== Left(ShimError.CallbacksNotSet),
        ShimError.fromStatus(3) ==== Left(ShimError.InvalidArgument),
        ShimError.fromStatus(4) ==== Left(ShimError.WindowNotOpened),
      )
    )

  private def genUnknownStatus: Gen[Int] =
    Gen.choice1(
      Gen.int(Range.linear(5, Int.MaxValue)),
      Gen.int(Range.linear(-1, Int.MinValue)),
    )

  def testUnknownStatus: Property =
    for {
      status <- genUnknownStatus.log("status")
    } yield ShimError.fromStatus(status) ==== Left(ShimError.UnknownStatus(status))

  def testUnknownStatusMessage: Property =
    for {
      status <- genUnknownStatus.log("status")
    } yield ShimError.UnknownStatus(status).message ==== s"The shim returned the unknown status ${status.toString}."

  def testMessages: Result = {
    val messages = List(
      ShimError.Panicked,
      ShimError.CallbacksNotSet,
      ShimError.InvalidArgument,
      ShimError.WindowNotOpened,
    ).map(_.message)
    Result.all(
      List(
        messages.distinct.length ==== 4,
        Result.assert(messages.forall(_.nonEmpty)).log("each message must have text"),
      )
    )
  }

}
