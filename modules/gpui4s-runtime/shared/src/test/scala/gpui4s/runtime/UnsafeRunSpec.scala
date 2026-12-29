package gpui4s.runtime

import cats.{Id, Monad}
import cats.syntax.all.*
import cats.effect.IO
import effectie.core.Fx
import effectie.instances.ce3.fx.given
import effectie.instances.future.fx.*
import effectie.instances.tries.fx.*
import effectie.syntax.all.*
import gpui4s.core.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.Try

/** @author Kevin Lee
  * @since 2026-12-29
  */
object UnsafeRunSpec extends Properties {

  override def tests: List[Test] = List(
    property("UnsafeRun[Id]: onDone gets the value one time, before the call returns", testValue),
    property("UnsafeRun[Id]: an exception becomes a Left, and the call does not throw", testFailure),
    example("one update with Fx[F] makes commands for Try, Future and IO, and starts no work", testFx),
  )

  private def results(value: => Int): List[Either[Throwable, Int]] = {
    val done = new AtomicReference(List.empty[Either[Throwable, Int]])
    UnsafeRun[Id].unsafeRunAsync[Int](value) { result =>
      val _ = done.updateAndGet(result :: _)
    }
    done.get
  }

  def testValue: Property =
    for {
      n <- Gen.int(Range.linear(-1000, 1000)).log("n")
    } yield results(n) ==== List(Right(n))

  def testFailure: Property =
    for {
      message <- Gen.string(Gen.alphaNum, Range.linear(1, 10)).log("message")
    } yield results(sys.error(message)).map(_.leftMap(_.getMessage)) ==== List(Left(message))

  /** An app selects `Try`, `Future` or `IO` in one place, because `update` needs only `Fx[F]`. */
  private def update[F[*]: Fx: Monad](started: AtomicInteger)(msg: Int, model: Int): (Int, Cmd[F, Int]) =
    (model + msg, Cmd.effect(effectOf[F](started.incrementAndGet()).map(_ + msg)))

  @SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
  def testFx: Result = {
    given ExecutionContext = ExecutionContext.global
    val started            = new AtomicInteger(0)
    val (a, tryCmd)        = update[Try](started)(1, 2)
    val (b, futureCmd)     = update[Future](started)(1, 2)
    val (c, ioCmd)         = update[IO](started)(1, 2)
    Result.all(
      List(
        (a, b, c) ==== ((3, 3, 3)),
        (tryCmd.actions.length, futureCmd.actions.length, ioCmd.actions.length) ==== ((1L, 1L, 1L)),
        started.get ==== 0,
      )
    )
  }

  /** The first result of an effect, for the tests that wait with munit. */
  def firstResult[F[*]: UnsafeRun, A](fa: => F[A]): Future[Either[Throwable, A]] = {
    val done = Promise[Either[Throwable, A]]()
    UnsafeRun[F].unsafeRunAsync(fa) { result =>
      val _ = done.trySuccess(result)
    }
    done.future
  }

}
