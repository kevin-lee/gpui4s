package gpui4s.runtime

import cats.syntax.all.*
import effectie.core.Fx
import effectie.syntax.all.*

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{ExecutionContext, Future, Promise}

/** The rules of [[UnsafeRun]] for one effect type. It builds the effects with `Fx`, as an app does.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
abstract class UnsafeRunRules[F[*]: UnsafeRun: Fx] extends munit.FunSuite {

  protected given executionContext: ExecutionContext = munitExecutionContext

  /** All results that `onDone` got. The `Future` completes a little after the first one, so it sees a second call. */
  private def results(fa: => F[Int]): Future[List[Either[String, Int]]] = {
    val all   = new AtomicReference(List.empty[Either[String, Int]])
    val first = Promise[Unit]()
    UnsafeRun[F].unsafeRunAsync(fa) { result =>
      val _ = all.updateAndGet(result.leftMap(_.getMessage) :: _)
      val _ = first.trySuccess(())
    }
    for {
      _ <- first.future
      _ <- (1 to 10).toList.traverse_(_ => Future(()))
    } yield all.get
  }

  test("onDone gets the value one time") {
    results(effectOf[F](21 * 2)).map(assertEquals(_, List(Right(42))))
  }

  test("a failure of the effect is a Left") {
    results(errorOf[F][Int](new RuntimeException("effect"))).map(assertEquals(_, List(Left("effect"))))
  }

  test("an exception inside the effect is a Left") {
    results(effectOf[F](sys.error("inside"))).map(assertEquals(_, List(Left("inside"))))
  }

  test("an exception while the effect is made is a Left, and unsafeRunAsync does not throw") {
    results(sys.error("made")).map(assertEquals(_, List(Left("made"))))
  }

}
