package gpui4s.runtime

import effectie.instances.future.fx.*
import effectie.syntax.all.*

import scala.concurrent.{ExecutionContext, Future}

/** Checks that munit runs a test that returns a `Future` on this platform.
  *
  * It uses the global `ExecutionContext` on purpose, so that the `Future` completes outside the call of the test.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
@SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
class FutureSpec extends munit.FunSuite {

  private given executionContext: ExecutionContext = ExecutionContext.global

  test("munit waits for a Future that completes on the global ExecutionContext") {
    Future(21 * 2).map(result => assertEquals(result, 42))
  }

  test("effectie: Fx[Future] builds an effect, and munit waits for its result") {
    effectOf[Future](21 * 2).map(result => assertEquals(result, 42))
  }

}
