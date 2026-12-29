package gpui4s.runtime

import cats.Id
import cats.effect.IO
import cats.effect.unsafe.implicits.global
import effectie.core.{Fx, ToFuture}
import effectie.instances.ce3.fx.given
import effectie.instances.ce3.toFuture.given
import effectie.instances.future.toFuture.*
import effectie.instances.id.fx.*
import effectie.instances.tries.fx.*
import effectie.instances.tries.toFuture.*

import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** @author Kevin Lee
  * @since 2026-12-29
  */
class UnsafeRunIdSpec extends UnsafeRunRules[Id]

class UnsafeRunTrySpec extends UnsafeRunRules[Try]

class UnsafeRunFutureSpec extends UnsafeRunRules[Future](using summon[UnsafeRun[Future]], TestFx.ofFuture)

/** `IO` has no direct instance in this module, so it uses `ToFuture[IO]` of effectie. */
class UnsafeRunToFutureSpec extends UnsafeRunRules[IO] {

  test("a cancelled IO is a failure") {
    UnsafeRunSpec
      .firstResult(IO.canceled.as(1))
      .map(result => assertEquals(result.left.map(_.getMessage), Left("The fiber was canceled")))
  }
}

class UnsafeRunPrioritySpec extends munit.FunSuite {

  test("the direct instance wins when a ToFuture is there too") {
    val _ = (summon[ToFuture[Try]], summon[ToFuture[Future]])
    assertEquals(summon[UnsafeRun[Try]], UnsafeRun.unsafeRunTry)
    assertEquals(summon[UnsafeRun[Future]], UnsafeRun.unsafeRunFuture)
  }
}

object TestFx {
  @SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
  private given executionContext: ExecutionContext = ExecutionContext.global

  /** It runs the work of a `Future` on the global `ExecutionContext`, so on another thread on Scala Native. */
  val ofFuture: Fx[Future] = {
    import effectie.instances.future.fx.*
    summon[Fx[Future]]
  }
}
