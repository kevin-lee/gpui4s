package gpui4s.headless

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import cats.syntax.all.*
import effectie.core.{Fx, ToFuture}
import effectie.instances.ce3.fx.given
import effectie.syntax.all.*
import gpui4s.ce3.given
import gpui4s.runtime.*
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.{AtomicLong, AtomicReference}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.Future
import scala.concurrent.duration.*

/** Effects that finish on another thread, with the Rust shim in a GPUI test window.
  *
  * The thread of a test is the User Interface (UI) thread. It waits inside the shim, as in a real app.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object WakeHeadlessSpec extends Properties {

  private given futureFx: Fx[Future] = TestFx.ofFuture

  override def tests: List[Test] = List(
    example("Future: a click starts work on another thread, and the window shows the result", testEffect[Future]),
    example("IO: a click starts work on another thread, and the window shows the result", testEffect[IO]),
    example("IO through ToFuture: the window shows the result", testToFuture),
    example("results of 8 threads that arrive together need few calls of onWake", testBurst),
    example("garbage collections on all threads during the wake path do not block or crash", testGc),
    example("a result after the window closed changes nothing", testLate),
    example("g4s_wake with no app does nothing, on this thread and on another one", testNoApp),
  )

  /** The threads that ran a function of the app. */
  final private class Threads {
    private val ids: AtomicReference[Set[Long]] = new AtomicReference(Set.empty)

    def add(): Unit = {
      val id = Thread.currentThread().threadId()
      val _  = ids.updateAndGet(_ + id)
    }

    def all: Set[Long] = ids.get
  }

  final private class TestApp[F[*]](
    errors: AtomicReference[List[RuntimeError]],
    ui: Threads,
    cmd: => Cmd[F, Int],
    onResult: () => Unit,
  ) extends AppEntry[F, Int, Int] {
    override def window: WindowOptions              = WindowOptions.titled("wake")
    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    /** The message 0 starts the command. Each result is added to the model. */
    override def program: Program[F, Int, Int] = Program(
      init = (0, Cmd.none),
      update = { (msg, model) =>
        ui.add()
        if (msg === 0) (model, cmd)
        else {
          onResult()
          (model + msg, Cmd.none)
        }
      },
      view = { model =>
        ui.add()
        div(text(model.show), button("start").p(10.px).onClick(0))
      },
      subscriptions = _ => Sub.none,
    )
  }

  /** Runs the test, and checks that the app had no error and that `update` and `view` used only this thread. */
  private def run[F[*]: UnsafeRun](cmd: => Cmd[F, Int], onResult: () => Unit)(test: HeadlessApp => Result): Result = {
    val errors = new AtomicReference(List.empty[RuntimeError])
    val ui     = new Threads
    val result = HeadlessApp.run(new TestApp(errors, ui, cmd, onResult)) { app =>
      Result.all(List(app.started ==== Right(()), test(app), Result.assert(app.treesAgree).log("the trees differ")))
    }
    Result.all(
      List(result, errors.get ==== List.empty, ui.all ==== Set(Thread.currentThread().threadId()))
    )
  }

  private def shows(count: Int): List[String] = List(count.show, "start")

  /** The work ends only after the click. Else it can be done while the UI thread still handles the click, and then the
    * result needs no wake.
    */
  private def testEffect[F[*]: UnsafeRun: Fx]: Result = {
    val work      = new Threads
    val isClicked = new CountDownLatch(1)
    run[F](
      Cmd.effect(effectOf[F] {
        work.add()
        if (isClicked.await(10L, TimeUnit.SECONDS)) 7 else 1
      }),
      () => (),
    ) { app =>
      val before  = app.drawnTexts
      val clicked = app.click("start")
      val waiting = app.drawnTexts
      isClicked.countDown()
      Result.all(
        List(
          before ==== shows(0),
          clicked ==== Right(()),
          waiting ==== shows(0),
          Result.assert(app.awaitTexts(shows(7))).log(s"the window shows ${app.drawnTexts.toString}"),
          work.all.size ==== 1,
          Result.assert(!work.all.contains(Thread.currentThread().threadId())).log("the work ran on the UI thread"),
          Result.assert(app.wakeCount >= 1).log("no wake"),
        )
      )
    }
  }

  def testToFuture: Result = {
    given toFuture: ToFuture[IO] = effectie.instances.ce3.toFuture.ioToFuture
    testEffect[IO](using UnsafeRun.unsafeRunToFuture[IO], summon[Fx[IO]])
  }

  /** An effect that only keeps `onDone`. So a test selects the thread and the time of the result. */
  final private class Manual[A](val start: (Either[Throwable, A] => Unit) => Unit)

  private given unsafeRunManual: UnsafeRun[Manual] with {
    override def unsafeRunAsync[A](fa: => Manual[A])(onDone: Either[Throwable, A] => Unit): Unit = fa.start(onDone)
  }

  /** The callbacks of effects that a test completes. */
  final private class Callbacks {
    private val all: AtomicReference[List[Either[Throwable, Int] => Unit]] = new AtomicReference(List.empty)

    def effects(count: Int): Cmd[Manual, Int] =
      List
        .fill(count)(Cmd.effect(new Manual[Int](onDone => {
          val _ = all.updateAndGet(onDone :: _)
        })))
        .combineAll

    /** Completes all effects with 1, on `count` threads. */
    def completeOn(count: Int): List[Thread] = {
      val callbacks = all.get
      callbacks.grouped(math.max(1, callbacks.length / count)).toList.map { group =>
        val thread = new Thread(() => group.foreach(_(Right(1))))
        thread.start()
        thread
      }
    }
  }

  def testBurst: Result = {
    val callbacks = new Callbacks
    run[Manual](callbacks.effects(800), () => ()) { app =>
      val _      = app.click("start")
      callbacks.completeOn(8).foreach(_.join())
      val before = app.drawnTexts
      val shown  = app.awaitTexts(shows(800))
      Result.all(
        List(
          before ==== shows(0),
          Result.assert(shown).log(s"the window shows ${app.drawnTexts.toString}"),
          // It is 1, but the app of a test that runs at the same time can add a wake.
          Result.assert(app.wakeCount <= 5).log(s"${app.wakeCount.show} calls of onWake"),
        )
      )
    }
  }

  /** 8 threads complete effects, a worker collects all the time, and this thread collects in each `update`. In the other
    * time, this thread is inside the shim.
    */
  def testGc: Result = {
    val count     = 64
    val callbacks = new Callbacks
    val correct   = new AtomicLong(0L)
    val worker    = GcWorker.start(GcWorker.Settings(100.micros, Long.MaxValue), _ => ())
    val result    = run[Manual](
      callbacks.effects(count),
      () => {
        val _ = correct.addAndGet(GcWork.allocateAndCollect())
      },
    ) { app =>
      val _       = app.click("start")
      val threads = callbacks.completeOn(8)
      val shown   = app.awaitTexts(shows(count))
      threads.foreach(_.join())
      Result.all(
        List(
          Result.assert(shown).log(s"the window shows ${app.drawnTexts.toString}"),
          correct.get ==== GcWork.TotalBytes * count.toLong,
        )
      )
    }
    val collected = GcWorkerSpec.awaitCollections(worker, 1L)
    val _         = worker.stop()
    Result.all(List(result, Result.assert(collected).log("the worker did not collect"), worker.incorrectRuns ==== 0L))
  }

  def testLate: Result = {
    val callbacks = new Callbacks
    run[Manual](callbacks.effects(8), () => ()) { app =>
      val _      = app.click("start")
      val closed = app.closeWindow()
      callbacks.completeOn(8).foreach(_.join())
      val texts  = app.drawnTexts
      Result.all(
        List(closed ==== Right(()), app.hasEnded ==== true, texts ==== shows(0), app.wakeCount ==== 0)
      )
    }
  }

  def testNoApp: Result = {
    val _      = ShimTestC.end()
    val thread = new Thread(() => ShimC.wake())
    thread.start()
    thread.join()
    ShimC.wake()
    ShimTestC.wakeCount().toInt ==== 0
  }

}
