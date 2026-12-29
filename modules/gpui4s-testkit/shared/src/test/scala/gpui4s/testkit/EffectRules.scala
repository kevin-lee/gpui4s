package gpui4s.testkit

import cats.syntax.all.*
import effectie.core.Fx
import effectie.syntax.all.*
import gpui4s.core.*
import gpui4s.runtime.*

import scala.concurrent.ExecutionContext

/** Runs apps with effects of one type, which can finish on another thread. The effects are built with `Fx`, as in an
  * app. The tests wait for the wakes of the backend, and they do not sleep.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
abstract class EffectRules[F[*]: UnsafeRun: Fx] extends munit.FunSuite {

  protected given executionContext: ExecutionContext = munitExecutionContext

  test("Cmd.effect: the result changes the tree") {
    val app = EffectApp.open(Cmd.effect(effectOf[F](7)))
    app.click()
    app.awaitResults(1).map(_ => assertEquals((app.shown, app.errors), ("7", List.empty)))
  }

  test("Cmd.attempt: the result and the failure become messages") {
    val toMsg = (result: Either[Throwable, Int]) => result.fold(_.getMessage.length, identity)
    val app   = EffectApp.open(
      Cmd.attempt(effectOf[F](7))(toMsg) |+| Cmd.attempt(errorOf[F][Int](new RuntimeException("four")))(toMsg)
    )
    app.click()
    app.awaitResults(2).map { _ =>
      assertEquals(app.shown.split(",").toList.sorted, List("4", "7"))
      assertEquals(app.errors, List.empty)
    }
  }

  test("a failure of Cmd.effect goes to onError, and the app continues") {
    val app = EffectApp.open(
      Cmd.effect(errorOf[F][Int](new RuntimeException("boom"))) |+| Cmd.effect(effectOf[F](7))
    )
    app.click()
    app.awaitResultsAndErrors(1, 1).map { _ =>
      assertEquals(app.shown, "7")
      assertEquals(app.errors.map(_.message), List("An effect failed: java.lang.RuntimeException: boom"))
    }
  }

  test("no result of 1000 effects is lost") {
    val count = 1000
    val app   = EffectApp.open((0 until count).toList.map(n => Cmd.effect(effectOf[F](n))).combineAll)
    app.click()
    app.awaitResults(count).map { _ =>
      assertEquals(app.shown.split(",").toList.flatMap(_.toIntOption).sorted, (0 until count).toList)
      assertEquals(app.errors, List.empty)
    }
  }

}
