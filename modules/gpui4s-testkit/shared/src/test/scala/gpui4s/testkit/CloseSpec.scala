package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{Future, Promise}

/** The question before a close, with the reference backend. A test completes the work itself, so it needs no wait.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object CloseSpec extends Properties {

  override def tests: List[Test] = List(
    example("with no marked work, the app closes with no question", testNoMark),
    example("marked work: the close button shows the question one time, and the window stays open", testQuestion),
    example("quit now: the app ends, and the late result is ignored", testQuitNow),
    example("wait: the app stays usable, gets the result, and then closes", testWait),
    example("wait: a failure closes the app too, for Cmd.attempt and for Cmd.effect", testFailure),
    example("wait: an exception of update closes the app too", testUpdateFails),
    example("wait: work that the result starts keeps the app open", testChain),
    example("wait: a second click asks again, and quit now ends the app", testAskAgain),
    example(
      "work that ends while the question is open: the question stays, and both answers end the app",
      testEndsFirst
    ),
    example("after the work, the app stays open and closes with no question", testDone),
    example("work that is done in the same pass sends no question", testDoneAtOnce),
    example("Cmd.quit asks while marked work runs, also for work of the same command", testCmdQuit),
    example("Cmd.quit after wait asks again", testCmdQuitAfterWait),
    example("Cmd.quit with marked work that is done at once ends the app after the result", testCmdQuitDone),
    example("Cmd.quitNow ends the app at once", testCmdQuitNow),
    example("the question has the text of the app", testText),
    example("an instance of UnsafeRun that throws gives one failure, and the work is done", testThrowingInstance),
    property("the question is set exactly while marked work is left, also when onDone comes 2 times", testCount),
    example("CloseDelayed with no work ends the app", testDelayedWithNoWork),
  )

  private val main: WindowId = WindowId(1L)

  /** @param messages all messages that `update` got, the first one first */
  final private case class App(
    backend: ReferenceBackend,
    allErrors: AtomicReference[List[RuntimeError]],
    allMessages: AtomicReference[List[String]],
  )
  private object App {
    extension (app: App) {
      def errors: List[String]   = app.allErrors.get.reverse.map(_.message)
      def messages: List[String] = app.allMessages.get.reverse
      def hasQuit: Boolean       = app.backend.tree.app === AppState.Quit
      def asks: Boolean          = app.backend.openQuestion.isDefined
      def isGuarded: Boolean     = app.backend.tree.closeQuestion.isDefined

      /** Sends the message to `update`, with a click on the button that has this name. */
      def press(name: String): Unit = {
        val nodes   = app.backend.tree.nodes
        val buttons = nodes.toList.collect {
          case (id, ReferenceNode.Div(_, listeners, _, children))
               if listeners.contains(EventKind.Click) &&
                 children.exists(nodes.get(_).contains(ReferenceNode.Text(name))) =>
            Event.Click(id, ClickSource.Mouse, Position(1.px, 1.px), Set.empty, ClickCount(1))
        }
        app.backend.send(buttons)
      }

      def wake(): Unit = {
        val _ = app.backend.runWake()
      }
    }
  }

  /** An app with a button for each command. A message with the name of a command starts it. */
  private def open[F[*]: UnsafeRun](question: CloseQuestion)(commands: (String, () => Cmd[F, String])*): App = {
    val app     = App(
      ReferenceBackend.create(),
      new AtomicReference(List.empty[RuntimeError]),
      new AtomicReference(List.empty[String]),
    )
    val byName  = commands.toMap
    val program = Program[F, List[String], String](
      init = (List.empty, Cmd.none),
      update = { (msg, model) =>
        val _ = app.allMessages.updateAndGet(msg :: _)
        if (msg === "throw") sys.error("update") else (msg :: model, byName.get(msg).fold(Cmd.none)(_()))
      },
      view = model =>
        div(
          text(model.reverse.mkString(",")),
          div(commands.toList.map { case (name, _) => button(name).onClick(name) }*)
        ),
      subscriptions = _ => Sub.none,
    )
    val _       = Runtime.start(
      program,
      WindowOptions("test", 300.px, 200.px),
      question,
      _ => List.empty,
      _ => List.empty,
      _ => List.empty,
      app.backend
    ) { error =>
      val _ = app.allErrors.updateAndGet(error :: _)
    }
    app.backend.send(List(Event.WindowOpened(main)))
    app
  }

  private def futures(commands: (String, () => Cmd[Future, String])*): App = open(CloseQuestion.default)(commands*)

  private def save(promise: Promise[String]): Cmd[Future, String] =
    Cmd.attempt(promise.future)(_.fold(_.getMessage, identity)).askBeforeClose

  def testNoMark: Result = {
    val promise = Promise[String]()
    val app     = futures("refresh" -> (() => Cmd.effect(promise.future)))
    app.press("refresh")
    val guarded = app.isGuarded
    app.backend.clickClose()
    promise.success("late")
    Result.all(
      List(
        guarded ==== false,
        app.asks ==== false,
        app.backend.runWake() ==== false,
        app.messages ==== List("refresh"),
        app.errors ==== List.empty,
      )
    )
  }

  def testQuestion: Result = {
    val app    = futures("save" -> (() => save(Promise[String]())))
    val before = app.isGuarded
    app.press("save")
    app.backend.clickClose()
    val asked  = app.backend.openQuestion
    app.backend.clickClose()
    app.backend.answer(CloseAnswer.Wait)
    Result.all(
      List(
        before ==== false,
        asked ==== Some(CloseQuestion.default),
        app.asks ==== false,
        app.hasQuit ==== false,
        app.backend.shape(main).isDefined ==== true,
      )
    )
  }

  def testQuitNow: Result = {
    val promise = Promise[String]()
    val app     = futures("save" -> (() => save(promise)))
    app.press("save")
    app.backend.clickClose()
    app.backend.answer(CloseAnswer.QuitNow)
    promise.success("late")
    app.press("save")
    Result.all(
      List(app.backend.runWake() ==== false, app.messages ==== List("save"), app.errors ==== List.empty)
    )
  }

  def testWait: Result = {
    val promise = Promise[String]()
    val app     = futures("save" -> (() => save(promise)), "other" -> (() => Cmd.none))
    app.press("save")
    app.backend.clickClose()
    app.backend.answer(CloseAnswer.Wait)
    app.press("other")
    val waiting = (app.hasQuit, app.messages)
    promise.success("saved")
    app.wake()
    Result.all(
      List(
        waiting ==== ((false, List("save", "other"))),
        app.messages ==== List("save", "other", "saved"),
        app.hasQuit ==== true,
        app.errors ==== List.empty,
      )
    )
  }

  def testFailure: Result = {
    def run(cmd: Promise[String] => Cmd[Future, String]): App = {
      val promise = Promise[String]()
      val app     = futures("save" -> (() => cmd(promise)))
      app.press("save")
      app.backend.clickClose()
      app.backend.answer(CloseAnswer.Wait)
      promise.failure(new RuntimeException("disk full"))
      app.wake()
      app
    }
    val attempt                                               = run(save)
    val effect = run(promise => Cmd.effect(promise.future).askBeforeClose)
    Result.all(
      List(
        attempt.messages ==== List("save", "disk full"),
        attempt.errors ==== List.empty,
        attempt.hasQuit ==== true,
        effect.messages ==== List("save"),
        effect.errors ==== List("An effect failed: java.lang.RuntimeException: disk full"),
        effect.hasQuit ==== true,
      )
    )
  }

  def testUpdateFails: Result = {
    val promise = Promise[String]()
    val app     = futures("save" -> (() => save(promise)))
    app.press("save")
    app.backend.clickClose()
    app.backend.answer(CloseAnswer.Wait)
    promise.success("throw")
    app.wake()
    Result.all(List(app.errors.length ==== 1, app.hasQuit ==== true))
  }

  def testChain: Result = {
    val first  = Promise[String]()
    val second = Promise[String]()
    val app    = futures("save" -> (() => save(first)), "upload" -> (() => save(second)))
    app.press("save")
    app.backend.clickClose()
    app.backend.answer(CloseAnswer.Wait)
    first.success("upload")
    app.wake()
    val middle = (app.hasQuit, app.isGuarded)
    second.success("done")
    app.wake()
    Result.all(
      List(middle ==== ((false, true)), app.hasQuit ==== true, app.messages ==== List("save", "upload", "done"))
    )
  }

  def testAskAgain: Result = {
    val app   = futures("save" -> (() => save(Promise[String]())))
    app.press("save")
    app.backend.clickClose()
    app.backend.answer(CloseAnswer.Wait)
    app.backend.clickClose()
    val asked = app.asks
    app.backend.answer(CloseAnswer.QuitNow)
    app.press("save")
    Result.all(List(asked ==== true, app.messages ==== List("save")))
  }

  def testEndsFirst: Result = {
    def run(answer: CloseAnswer): Result = {
      val promise = Promise[String]()
      val app     = futures("save" -> (() => save(promise)))
      app.press("save")
      app.backend.clickClose()
      promise.success("saved")
      app.wake()
      val before  = (app.asks, app.hasQuit, app.messages)
      app.backend.answer(answer)
      app.press("save")
      Result.all(
        List(
          before ==== ((true, false, List("save", "saved"))),
          // `Quit` comes from the runtime after "wait". After "quit now", the backend closed the window.
          app.hasQuit ==== (answer === CloseAnswer.Wait),
          app.messages ==== List("save", "saved"),
        )
      )
    }
    Result.all(CloseAnswer.values.toList.map(run))
  }

  def testDone: Result = {
    val promise = Promise[String]()
    val app     = futures("save" -> (() => save(promise)))
    app.press("save")
    promise.success("saved")
    app.wake()
    val open    = app.hasQuit
    app.backend.clickClose()
    app.press("save")
    Result.all(
      List(open ==== false, app.isGuarded ==== false, app.asks ==== false, app.messages ==== List("save", "saved"))
    )
  }

  def testDoneAtOnce: Result = {
    val app    = futures("save" -> (() => save(Promise.successful("saved"))))
    val before = app.backend.batches
    app.press("save")
    Result.all(
      List(
        app.messages ==== List("save", "saved"),
        // The 2 changes of the text, and nothing else.
        app.backend.batches - before ==== 2,
        app.isGuarded ==== false,
      )
    )
  }

  def testCmdQuit: Result = {
    def run(cmd: Promise[String] => Cmd[Future, String]): Result = {
      val promise = Promise[String]()
      val app     = futures("go" -> (() => cmd(promise)))
      app.press("go")
      val asked   = (app.asks, app.hasQuit)
      app.backend.answer(CloseAnswer.Wait)
      val waiting = app.hasQuit
      promise.success("saved")
      app.wake()
      Result.all(
        List(
          asked ==== ((true, false)),
          waiting ==== false,
          app.hasQuit ==== true,
          app.messages ==== List("go", "saved"),
          app.errors ==== List.empty,
        )
      )
    }
    Result.all(
      List(
        run(save(_) |+| Cmd.quit),
        run(Cmd.quit |+| save(_)),
        run(promise => (Cmd.quit |+| save(promise)).askBeforeClose)
      )
    )
  }

  def testCmdQuitAfterWait: Result = {
    val app     = futures("save" -> (() => save(Promise[String]())), "quit" -> (() => Cmd.quit))
    app.press("save")
    app.press("quit")
    app.backend.answer(CloseAnswer.Wait)
    val waiting = app.asks
    app.press("quit")
    Result.all(List(waiting ==== false, app.asks ==== true, app.hasQuit ==== false))
  }

  def testCmdQuitDone: Result = {
    val app = futures("go" -> (() => save(Promise.successful("saved")) |+| Cmd.quit))
    app.press("go")
    Result.all(List(app.asks ==== false, app.hasQuit ==== true, app.messages ==== List("go", "saved")))
  }

  def testCmdQuitNow: Result = {
    val app = futures("save" -> (() => save(Promise[String]())), "stop" -> (() => Cmd.quitNow))
    app.press("save")
    app.backend.clickClose()
    app.press("stop")
    Result.all(List(app.asks ==== false, app.hasQuit ==== true, app.errors ==== List.empty))
  }

  def testText: Result = {
    val question = CloseQuestion("저장 중", "detail", "기다리기", "종료")
    val app      = open[Future](question)("save" -> (() => save(Promise[String]())))
    app.press("save")
    app.backend.clickClose()
    app.backend.openQuestion ==== Some(question)
  }

  /** An effect that only keeps `onDone`, so a test can call it more than one time. */
  final private class Manual[A](val start: (Either[Throwable, A] => Unit) => Unit)

  private given unsafeRunManual: UnsafeRun[Manual] with {
    override def unsafeRunAsync[A](fa: => Manual[A])(onDone: Either[Throwable, A] => Unit): Unit = fa.start(onDone)
  }

  def testThrowingInstance: Result = {
    val before = new Manual[String](_ => sys.error("before"))
    val after  = new Manual[String]({ onDone =>
      onDone("result".asRight)
      sys.error("after")
    })
    val app    = open[Manual](CloseQuestion.default)(
      "effect"  -> (() => Cmd.effect(before).askBeforeClose),
      "attempt" -> (() => Cmd.attempt(before)(_.fold(_.getMessage, identity)).askBeforeClose),
      "both"    -> (() => Cmd.effect(after).askBeforeClose),
    )
    app.press("effect")
    app.press("attempt")
    app.press("both")
    Result.all(
      List(
        app.messages ==== List("effect", "attempt", "before", "both", "result"),
        app.errors ==== List("An effect failed: java.lang.RuntimeException: before"),
        app.isGuarded ==== false,
      )
    )
  }

  def testCount: Property =
    for {
      count  <- Gen.int(Range.linear(1, 20)).log("count")
      order  <- Gen.list(Gen.int(Range.linear(0, 1000)), Range.singleton(count)).map(_.zipWithIndex.sorted).log("order")
      result <- Gen.element1("result".asRight[Throwable], new RuntimeException("boom").asLeft[String]).log("result")
    } yield {
      val callbacks = new AtomicReference(Map.empty[Int, Either[Throwable, String] => Unit])
      val app       = open[Manual](CloseQuestion.default)(
        "start" -> { () =>
          (0 until count)
            .toList
            .map { index =>
              val work = new Manual[String]({ onDone =>
                val _ = callbacks.updateAndGet(_.updated(index, onDone))
              })
              Cmd.attempt(work)(_.fold(_.getMessage, identity)).askBeforeClose
            }
            .combineAll
        }
      )
      app.press("start")
      val guarded   = order.map {
        case (_, index) =>
          val before = app.isGuarded
          (1 to 2).foreach { _ =>
            callbacks.get.get(index).foreach(_(result))
            app.wake()
          }
          before
      }
      Result.all(
        List(
          guarded ==== List.fill(count)(true),
          app.isGuarded ==== false,
          app.messages.length ==== count + 1,
          app.errors ==== List.empty,
        )
      )
    }

  def testDelayedWithNoWork: Result = {
    val app = futures()
    app.backend.send(List(Event.CloseDelayed))
    app.hasQuit ==== true
  }

}
