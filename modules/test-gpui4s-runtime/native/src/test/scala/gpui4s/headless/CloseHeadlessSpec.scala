package gpui4s.headless

import cats.syntax.all.*
import gpui4s.runtime.*
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{blocking, ExecutionContext, Future}

/** The question before a close, with the Rust shim in a GPUI test window. The work runs on other threads, and the test
  * says when it ends. No test sleeps.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object CloseHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("the close button shows the question one time, and the window stays open", testQuestion),
    example("quit now ends the app, and the late result is ignored", testQuitNow),
    example("wait: the app stays usable, gets the result of another thread, and then ends", testWait),
    example("wait: a failure on another thread ends the app too", testFailure),
    example("wait: 64 results of several threads all count, and the app ends after the last one", testMany),
    example("work that ends while the question is open: both answers end the app", testEndsFirst),
    example("with no marked work, the app closes with no question", testNoWork),
    example("Cmd.quit shows the question, and Cmd.quitNow ends the app", testCmdQuit),
    example("a quit from the Dock shows the question, and wait keeps the app open until the work is done", testDock),
  )

  /** Work that waits on another thread until the test ends it.
    *
    * @param messages the messages that `update` got, the last one first
    */
  final private class TestApp(count: Int, fails: Boolean) extends AppEntry[Future, Int, String] {
    private val latch: CountDownLatch                   = new CountDownLatch(1)
    private val seen: AtomicReference[List[String]]     = new AtomicReference(List.empty)
    private val problems: AtomicReference[List[String]] = new AtomicReference(List.empty)

    def finishWork(): Unit     = latch.countDown()
    def messages: List[String] = seen.get.reverse
    def errors: List[String]   = problems.get.reverse

    override def window: WindowOptions              = WindowOptions.titled("close")
    override def closeQuestion: CloseQuestion       = CloseQuestion("저장 중", "detail", "Wait", "Quit")
    override def onError(error: RuntimeError): Unit = {
      val _ = problems.updateAndGet(error.message :: _)
    }

    @SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
    private def work: Future[String] = Future {
      blocking(latch.await())
      if (fails) sys.error("disk full") else "saved"
    }(ExecutionContext.global)

    override def program: Program[Future, Int, String] = Program(
      init = (0, Cmd.none),
      update = { (msg, model) =>
        val _ = seen.updateAndGet(msg :: _)
        msg match {
          case "save" => (model, List.fill(count)(Cmd.effect(work).askBeforeClose).combineAll)
          case "quit" => (model, Cmd.quit)
          case "stop" => (model, Cmd.quitNow)
          case _ => (model + 1, Cmd.none)
        }
      },
      view = model =>
        div(
          text(model.show),
          div(List("save", "add", "quit", "stop").map(name => button(name).p(10.px).onClick(name))*)
        ),
      subscriptions = _ => Sub.none,
    )
  }

  private def run(entry: TestApp)(test: HeadlessApp => List[Result]): Result =
    HeadlessApp.run(entry) { app =>
      val results = test(app)
      // A failed test must not leave threads that wait.
      entry.finishWork()
      Result.all((app.started ==== Right(())) :: Result.assert(app.treesAgree).log("the trees differ") :: results)
    }

  private val refused: Either[BackendError, Unit] = Left(BackendError.InvalidArgument)
  private val done: Either[BackendError, Unit]    = Right(())

  def testQuestion: Result = {
    val entry = new TestApp(1, fails = false)
    run(entry) { app =>
      val before = app.question
      val _      = app.click("save")
      val first  = app.closeWindow()
      val asked  = app.question
      val second = app.closeWindow()
      val answer = app.answer("Wait")
      List(
        before ==== None,
        first ==== refused,
        asked ==== Some("저장 중"),
        second ==== refused,
        answer ==== done,
        app.question ==== None,
        app.hasEnded ==== false,
      )
    }
  }

  def testQuitNow: Result = {
    val entry = new TestApp(1, fails = false)
    run(entry) { app =>
      val _      = app.click("save")
      val _      = app.closeWindow()
      val answer = app.answer("Quit")
      val ended  = app.hasEnded
      entry.finishWork()
      List(answer ==== done, ended ==== true, entry.messages ==== List("save"), entry.errors ==== List.empty)
    }
  }

  def testWait: Result = {
    val entry = new TestApp(1, fails = false)
    run(entry) { app =>
      val _      = app.click("save")
      val _      = app.closeWindow()
      // The app reacts while the question is open, and after the answer.
      val behind = app.click("add")
      val texts  = app.drawnTexts.take(1)
      val _      = app.answer("Wait")
      val _      = app.click("add")
      val later  = (app.drawnTexts.take(1), app.hasEnded)
      entry.finishWork()
      List(
        behind ==== done,
        texts ==== List("1"),
        later ==== ((List("2"), false)),
        app.awaitEnd() ==== true,
        entry.messages ==== List("save", "add", "add", "saved"),
        entry.errors ==== List.empty,
      )
    }
  }

  def testFailure: Result = {
    val entry = new TestApp(1, fails = true)
    run(entry) { app =>
      val _ = app.click("save")
      val _ = app.closeWindow()
      val _ = app.answer("Wait")
      entry.finishWork()
      List(
        app.awaitEnd() ==== true,
        entry.messages ==== List("save"),
        entry.errors ==== List("An effect failed: java.lang.RuntimeException: disk full"),
      )
    }
  }

  def testMany: Result = {
    val count = 64
    val entry = new TestApp(count, fails = false)
    run(entry) { app =>
      val _ = app.click("save")
      val _ = app.closeWindow()
      val _ = app.answer("Wait")
      entry.finishWork()
      List(app.awaitEnd() ==== true, entry.messages.count(_ === "saved") ==== count, entry.errors ==== List.empty)
    }
  }

  def testEndsFirst: Result = Result.all(List("Wait", "Quit").map { label =>
    val entry = new TestApp(1, fails = false)
    run(entry) { app =>
      val _      = app.click("save")
      val _      = app.closeWindow()
      entry.finishWork()
      val shown  = app.awaitTexts(List("1", "save", "add", "quit", "stop"))
      val open   = (app.question, app.hasEnded)
      val answer = app.answer(label)
      List(
        shown ==== true,
        open ==== ((Some("저장 중"), false)),
        answer ==== done,
        app.hasEnded ==== true,
        entry.messages ==== List("save", "saved"),
      )
    }
  })

  def testNoWork: Result = {
    val entry = new TestApp(1, fails = false)
    run(entry) { app =>
      val _      = app.click("save")
      entry.finishWork()
      val shown  = app.awaitTexts(List("1", "save", "add", "quit", "stop"))
      val open   = app.hasEnded
      val closed = app.closeWindow()
      List(shown ==== true, open ==== false, closed ==== done, app.question ==== None, app.hasEnded ==== true)
    }
  }

  def testCmdQuit: Result = {
    val entry = new TestApp(1, fails = false)
    run(entry) { app =>
      val _     = app.click("save")
      val _     = app.click("quit")
      val asked = (app.question, app.hasEnded)
      val _     = app.answer("Wait")
      val _     = app.click("stop")
      List(asked ==== ((Some("저장 중"), false)), app.question ==== None, app.hasEnded ==== true)
    }
  }

  /** After "wait", the event loop ends, and `g4s_run` returns. After "quit now", macOS ends the process. */
  def testDock: Result = {
    val entry = new TestApp(1, fails = false)
    val waits = run(entry) { app =>
      val _     = app.click("save")
      val quit  = app.dockQuit()
      val asked = app.question
      val _     = app.answer("Wait")
      val open  = app.hasEnded
      entry.finishWork()
      List(quit ==== refused, asked ==== Some("저장 중"), open ==== false, app.awaitEnd() ==== true)
    }
    val other = new TestApp(1, fails = false)
    val quits = run(other) { app =>
      val first = app.click("save")
      val _     = app.dockQuit()
      val quit  = app.answer("Quit")
      other.finishWork()
      List(first ==== done, quit ==== done, app.closeWindow() ==== refused, other.messages ==== List("save"))
    }
    Result.all(List(waits, quits))
  }

}
