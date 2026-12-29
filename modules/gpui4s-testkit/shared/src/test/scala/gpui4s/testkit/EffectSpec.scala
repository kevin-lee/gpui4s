package gpui4s.testkit

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import effectie.instances.ce3.fx.given
import effectie.instances.ce3.toFuture.given
import gpui4s.runtime.{TestFx, UnsafeRun}

import scala.concurrent.Future

/** @author Kevin Lee
  * @since 2026-12-29
  */
class EffectFutureSpec extends EffectRules[Future](using summon[UnsafeRun[Future]], TestFx.ofFuture)

/** `IO` through `ToFuture[IO]` of effectie. `gpui4s-cats-effect3` tests its direct instance. */
class EffectToFutureSpec extends EffectRules[IO]
