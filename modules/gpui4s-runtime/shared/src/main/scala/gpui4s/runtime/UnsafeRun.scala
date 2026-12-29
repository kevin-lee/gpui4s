package gpui4s.runtime

import cats.Id
import cats.syntax.all.*
import effectie.core.ToFuture

import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Starts an effect, and gives its result to a callback. Only the runtime uses it.
  *
  * An app builds its effects with `Fx` of effectie or with the functions of the effect type. This type class runs them.
  *
  * Rules for each instance:
  *
  *   1. It calls `onDone` one time.
  *   1. It does not throw. A failure goes to `onDone` as a `Left`.
  *   1. It can call `onDone` on each thread, before or after `unsafeRunAsync` returns.
  *
  * `Id`, `Try` and `Future` need no import. Each other type with a `ToFuture` of effectie works after an import of that
  * instance. The module `gpui4s-cats-effect3` has an instance for `IO` that needs no `Future`.
  *
  * The work of `Id` and `Try` runs on the User Interface (UI) thread, so the window does not react during that time.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
trait UnsafeRun[F[*]] {
  def unsafeRunAsync[A](fa: => F[A])(onDone: Either[Throwable, A] => Unit): Unit
}
object UnsafeRun extends UnsafeRunLowPriority {

  def apply[F[*]: UnsafeRun]: UnsafeRun[F] = summon[UnsafeRun[F]]

  given unsafeRunId: UnsafeRun[Id] with {
    override def unsafeRunAsync[A](fa: => Id[A])(onDone: Either[Throwable, A] => Unit): Unit =
      onDone(Either.catchNonFatal[A](fa))
  }

  given unsafeRunTry: UnsafeRun[Try] with {
    override def unsafeRunAsync[A](fa: => Try[A])(onDone: Either[Throwable, A] => Unit): Unit =
      onDone(Either.catchNonFatal(fa).flatMap(_.toEither))
  }

  given unsafeRunFuture: UnsafeRun[Future] with {
    override def unsafeRunAsync[A](fa: => Future[A])(onDone: Either[Throwable, A] => Unit): Unit =
      runFuture(fa)(onDone)
  }
}

/** The compiler prefers the instances of [[UnsafeRun]] to the ones here. */
sealed private[runtime] trait UnsafeRunLowPriority {

  given unsafeRunToFuture[F[*]: ToFuture]: UnsafeRun[F] with {
    override def unsafeRunAsync[A](fa: => F[A])(onDone: Either[Throwable, A] => Unit): Unit =
      runFuture(ToFuture[F].unsafeToFuture(fa))(onDone)
  }

  /** `onDone` only puts the result in a queue, so it can run on the thread that completes the `Future`. */
  protected def runFuture[A](future: => Future[A])(onDone: Either[Throwable, A] => Unit): Unit =
    Either.catchNonFatal(future) match {
      case Right(started) => started.onComplete(result => onDone(result.toEither))(ExecutionContext.parasitic)
      case Left(cause) => onDone(cause.asLeft)
    }
}
