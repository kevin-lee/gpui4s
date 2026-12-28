package gpui4s.spike.web

import hedgehog.*
import hedgehog.runner.*

import scala.scalajs.js

/** No test here loads the shim. The browser test checks a real Rust panic.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ShimCallSpec extends Properties {

  override def tests: List[Test] = List(
    property("run gives the result of fromStatus when the call returns", testStatus),
    property("run gives UnexpectedException with the message for a JavaScript error", testJavaScriptError),
    property("run gives UnexpectedException with the message for a Scala exception", testScalaException),
    example("describe gives the class name when an exception has no message", testNoMessage),
  )

  private def genMessage: Gen[String] = Gen.string(Gen.alphaNum, Range.linear(1, 20))

  def testStatus: Property =
    for {
      status <- Gen.int(Range.linearFrom(0, -10, 10)).log("status")
    } yield ShimCall.run(status) ==== ShimError.fromStatus(status)

  def testJavaScriptError: Property =
    for {
      message <- genMessage.log("message")
    } yield ShimCall.run(js.special.`throw`(new js.TypeError(message))) ====
      Left(ShimError.UnexpectedException(s"TypeError: $message"))

  def testScalaException: Property =
    for {
      message <- genMessage.log("message")
    } yield ShimCall.run(sys.error(message)) ==== Left(ShimError.UnexpectedException(message))

  def testNoMessage: Result =
    ShimCall.describe(new RuntimeException()) ==== "java.lang.RuntimeException"

}
