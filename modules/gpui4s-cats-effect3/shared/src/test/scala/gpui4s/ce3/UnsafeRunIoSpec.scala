package gpui4s.ce3

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import effectie.core.ToFuture
import effectie.instances.ce3.fx.given
import effectie.instances.ce3.toFuture.given
import gpui4s.ce3.given
import gpui4s.runtime.{UnsafeRun, UnsafeRunRules, UnsafeRunSpec}
import gpui4s.testkit.EffectRules

import scala.concurrent.duration.*

/** The direct instance for `IO`. `ToFuture[IO]` is imported too, to show that the direct one wins.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
class UnsafeRunIoSpec extends UnsafeRunRules[IO] {

  test("the direct instance wins when ToFuture[IO] is there too") {
    val _ = summon[ToFuture[IO]]
    assertEquals(summon[UnsafeRun[IO]].getClass.getName, unsafeRunIo.getClass.getName)
  }

  test("a cancelled IO is a failure") {
    UnsafeRunSpec
      .firstResult(IO.canceled.as(1))
      .map(result => assertEquals(result.left.map(_.getMessage), Left("The fiber was canceled")))
  }

  test("an IO that waits gives its result") {
    UnsafeRunSpec.firstResult(IO.sleep(1.milli) *> IO.async_[Int](_(Right(7)))).map(assertEquals(_, Right(7)))
  }
}

class EffectIoSpec extends EffectRules[IO]
