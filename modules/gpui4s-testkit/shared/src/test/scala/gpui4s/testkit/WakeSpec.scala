package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import scala.concurrent.{Future, Promise}

/** Effects that finish after the pass that started them. A test completes a `Promise`, and the callback of gpui4s runs
  * at once on the thread of the test. So these tests need no wait.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object WakeSpec extends Properties {

  override def tests: List[Test] = List(
    example("a result waits for the wake, and then changes the tree", testWaits),
    property("the results of one wake come in the order of their completion, in one pass", testOrder),
    example("a result that is there in the pass needs no wake", testNoWake),
    example("a failure of Cmd.effect goes to onError, and one of Cmd.attempt becomes a message", testFailures),
    example("a result after the window closed changes nothing, and a failure is not reported", testLate),
    example("results from before the close are handled, but the closed window does not change", testClosedBeforeWake),
    example("a wake before the start does nothing", testWakeBeforeStart),
  )

  private def newPromises(count: Int): List[Promise[Int]] = List.fill(count)(Promise[Int]())

  /** The button starts all effects. The text shows the results in the order in which they arrive. */
  private def app(cmd: => Cmd[Future, Int]): EffectApp[Future] = EffectApp.open(cmd)

  def testWaits: Result = {
    val promise = Promise[Int]()
    val test    = app(Cmd.effect(promise.future))
    test.click()
    val none    = test.backend.runWake()
    promise.success(7)
    val waiting = test.shown
    val woken   = test.backend.runWake()
    Result.all(
      List(
        none ==== false,
        waiting ==== "",
        woken ==== true,
        test.shown ==== "7",
        test.backend.runWake() ==== false,
        test.errors ==== List.empty,
      )
    )
  }

  def testOrder: Property =
    for {
      count <- Gen.int(Range.linear(1, 30)).log("count")
      order <- Gen
                 .list(Gen.int(Range.linear(0, 1000)), Range.singleton(count))
                 .map(_.zipWithIndex.sorted.map { case (_, index) => index })
                 .log("order")
    } yield {
      val promises = newPromises(count)
      val test     = app(promises.map(promise => Cmd.effect(promise.future)).combineAll)
      test.click()
      val before   = test.backend.batches
      order.foreach(index => promises.lift(index).foreach(_.success(index)))
      val woken    = test.backend.runWake()
      Result.all(
        List(
          woken ==== true,
          test.shown ==== order.mkString(","),
          test.backend.batches - before ==== 1,
          test.backend.runWake() ==== false,
        )
      )
    }

  def testNoWake: Result = {
    val test = app(Cmd.effect(Future.successful(7)))
    test.click()
    Result.all(List(test.shown ==== "7", test.backend.nextWake.isCompleted ==== false))
  }

  def testFailures: Result = {
    val effect  = Promise[Int]()
    val attempt = Promise[Int]()
    val test    = app(
      Cmd.effect(effect.future) |+| Cmd.attempt(attempt.future)(_.fold(_.getMessage.length, identity))
    )
    test.click()
    effect.failure(new RuntimeException("effect"))
    attempt.failure(new RuntimeException("attempt"))
    val _       = test.backend.runWake()
    Result.all(
      List(
        test.shown ==== "7",
        test.errors.map(_.message) ==== List("An effect failed: java.lang.RuntimeException: effect"),
      )
    )
  }

  def testLate: Result = {
    val promises = newPromises(2)
    val test     = app(promises.map(promise => Cmd.effect(promise.future)).combineAll)
    test.click()
    test.close()
    promises.zipWithIndex.foreach {
      case (promise, 0) => promise.success(7)
      case (promise, _) => promise.failure(new RuntimeException("late"))
    }
    Result.all(
      List(test.backend.runWake() ==== false, test.shown ==== "", test.errors ==== List.empty)
    )
  }

  def testClosedBeforeWake: Result = {
    val promises = newPromises(2)
    val test     = app(promises.map(promise => Cmd.effect(promise.future)).combineAll)
    test.click()
    promises.zipWithIndex.foreach {
      case (promise, 0) => promise.success(7)
      case (promise, _) => promise.failure(new RuntimeException("late"))
    }
    val batches  = test.backend.batches
    test.close()
    Result.all(
      List(
        test.shown ==== "",
        test.backend.batches ==== batches,
        test.errors.map(_.message) ==== List("An effect failed: java.lang.RuntimeException: late"),
      )
    )
  }

  def testWakeBeforeStart: Result = {
    val backend = ReferenceBackend.create()
    backend.wake()
    Result.all(List(backend.nextWake.isCompleted ==== false, backend.runWake() ==== false))
  }

}
