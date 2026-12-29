package gpui4s.ce3

import cats.effect.IO
import cats.effect.unsafe.IORuntime
import gpui4s.runtime.UnsafeRun

/** Runs an `IO` on its `IORuntime`, and gets the result with no `Future`. A cancelled `IO` is a failure with a
  * `CancellationException`.
  *
  * {{{
  * import cats.effect.IO
  * import cats.effect.unsafe.implicits.global
  * import gpui4s.ce3.given
  * import gpui4s.ui.*
  *
  * object App extends Gpui4sApp[IO, Model, Msg] { ... }
  * }}}
  *
  * The app does not use `IOApp`, because `IOApp` and GPUI both need the main thread.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
given unsafeRunIo(using IORuntime): UnsafeRun[IO] with {

  /** `IO.defer` also makes the `IO` on the `IORuntime`, and it catches an exception of `fa`. */
  override def unsafeRunAsync[A](fa: => IO[A])(onDone: Either[Throwable, A] => Unit): Unit =
    IO.defer(fa).unsafeRunAsync(onDone)
}
