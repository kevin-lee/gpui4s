package gpui4s.spike.web

import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object ShimErrorSpec extends Properties {

  override def tests: List[Test] = List(
    example("fromStatus gives the result of each known status", testKnownStatuses),
    property("fromStatus gives UnknownStatus for each other status", testUnknownStatus),
    property("the message has the status or the reason of the error", testMessageDetails),
    example("each known error has its own message", testMessages),
  )

  private val knownStatuses: List[(Int, Either[ShimError, Unit])] = List(
    0 -> Right(()),
    1 -> Left(ShimError.Panicked),
    2 -> Left(ShimError.CallbacksNotSet),
    3 -> Left(ShimError.InvalidArgument),
    5 -> Left(ShimError.AlreadyStarted),
  )

  def testKnownStatuses: Result =
    Result.all(knownStatuses.map { case (status, expected) => ShimError.fromStatus(status) ==== expected })

  /** Status 4 is a status of the C front end only. */
  private def genUnknownStatus: Gen[Int] =
    Gen.choice1(
      Gen.constant(4),
      Gen.int(Range.linear(6, Int.MaxValue)),
      Gen.int(Range.linear(-1, Int.MinValue)),
    )

  def testUnknownStatus: Property =
    for {
      status <- genUnknownStatus.log("status")
    } yield ShimError.fromStatus(status) ==== Left(ShimError.UnknownStatus(status))

  def testMessageDetails: Property =
    for {
      status <- genUnknownStatus.log("status")
      reason <- Gen.string(Gen.alphaNum, Range.linear(1, 20)).log("reason")
    } yield Result.all(
      List(
        ShimError.UnknownStatus(status).message ==== s"The shim returned the unknown status ${status.toString}.",
        ShimError.NotLoaded(reason).message ==== s"The browser could not load the shim: $reason",
        ShimError.UnexpectedException(reason).message ====
          s"The call of the shim ended with an exception: $reason",
      )
    )

  def testMessages: Result = {
    val messages = knownStatuses.collect { case (_, Left(error)) => error.message }
    Result.all(
      List(
        messages.distinct.length ==== 4,
        Result.assert(messages.forall(_.nonEmpty)).log("each message must have text"),
      )
    )
  }

}
