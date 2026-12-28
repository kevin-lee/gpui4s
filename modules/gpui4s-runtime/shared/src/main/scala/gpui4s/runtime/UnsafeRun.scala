package gpui4s.runtime

import cats.Id
import cats.syntax.all.*

/** Starts an effect, and gives its result to a callback. Only the runtime uses it.
  *
  * Rules for each instance:
  *
  *   1. It calls `onDone` one time.
  *   1. It does not throw. A failure goes to `onDone` as a `Left`.
  *
  * This version runs only `Id`, which calls `onDone` before `unsafeRunAsync` returns.
  * An effect that finishes later also needs a way to wake the User Interface (UI) thread, which this version
  * does not have.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
trait UnsafeRun[F[*]] {
  def unsafeRunAsync[A](fa: => F[A])(onDone: Either[Throwable, A] => Unit): Unit
}
object UnsafeRun {

  def apply[F[*]: UnsafeRun]: UnsafeRun[F] = summon[UnsafeRun[F]]

  given unsafeRunId: UnsafeRun[Id] with {
    override def unsafeRunAsync[A](fa: => Id[A])(onDone: Either[Throwable, A] => Unit): Unit =
      onDone(Either.catchNonFatal[A](fa))
  }
}
