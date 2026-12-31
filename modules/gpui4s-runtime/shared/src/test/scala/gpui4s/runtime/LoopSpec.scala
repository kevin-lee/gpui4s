package gpui4s.runtime

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object LoopSpec extends Properties {

  override def tests: List[Test] = List(
    example("WindowOpened starts the app, and gives the first command one time", testWindowOpened),
    example("WindowClosed ends the app, and the events after it change nothing", testWindowClosed),
    example("a result and a failure of an effect after WindowClosed are ignored", testEffectsAfterClose),
    example("the work of a message before WindowClosed still starts", testWorkBeforeClose),
    example("StartFailed ends the app with the reason", testStartFailed),
    example("an event of a different window is an error, and the app continues", testUnknownWindow),
    property("view runs one time for all messages of a pass, and not without a message", testViewRuns),
    example("all errors are data, and each has a message", testMessages),
  )

  private def noExtras[Model, Msg]: Loop.Extras[Model, Msg] =
    Loop.Extras(_ => List.empty, _ => List.empty, _ => List.empty)

  private val window: WindowOptions = WindowOptions("test", 100.px, 100.px)
  private val other: WindowId       = WindowId(9L)

  /** The model is the list of messages, the newest first. */
  private def program(view: List[Int] => Element[Int]): Program[Id, List[Int], Int] = Program(
    init = (List.empty, Cmd.effect(100)),
    update = (msg, model) => (msg :: model, Cmd.effect(msg + 1)),
    view = view,
    subscriptions = _ => Sub.none,
  )

  private val simple: Program[Id, List[Int], Int] = program(model => button(model.mkString(",")).onClick(1))

  private val click: Event =
    Event.Click(NodeId(1L), ClickSource.Mouse, Position(0.px, 0.px), Set.empty, ClickCount(1))

  private def run(events: Event*): Either[Throwable, Loop.Step[Id, List[Int], Int]] =
    Loop.start(simple, window, noExtras).map { started =>
      Loop.pass(simple, noExtras, started.state, List(Inbound.Events(Batch(events.toList, List.empty).asRight)))
    }

  private def summary(
    result: Either[Throwable, Loop.Step[Id, List[Int], Int]]
  ): Option[(Phase, List[Int], Int, Int, List[RuntimeError])] =
    result.toOption.map { step =>
      (step.state.phase, step.state.model, step.commands.length, step.cmd.actions.length.toInt, step.errors)
    }

  def testWindowOpened: Result = Result.all(
    List(
      Loop.start(simple, window, noExtras).toOption.map(_.state.phase) ==== Some(Phase.Starting),
      summary(run(Event.WindowOpened(Loop.MainWindow))) ====
        Some((Phase.Running, List.empty, 0, 1, List.empty)),
      summary(run(Event.WindowOpened(Loop.MainWindow), Event.WindowOpened(Loop.MainWindow))) ====
        Some((Phase.Running, List.empty, 0, 1, List.empty)),
    )
  )

  def testWindowClosed: Result =
    summary(run(Event.WindowClosed(Loop.MainWindow), click, Event.WindowOpened(Loop.MainWindow))) ====
      Some((Phase.Ended(EndReason.WindowClosed), List.empty, 0, 0, List.empty))

  def testEffectsAfterClose: Result = {
    val closed  = Inbound.Events[Int](Batch(List(Event.WindowClosed(Loop.MainWindow)), List.empty).asRight)
    val effects = List(
      Inbound.EffectDone(() => 7, AppFunction.AttemptToMsg),
      Inbound.EffectFailed[Int](new RuntimeException("late"))
    )
    summary(
      Loop.start(simple, window, noExtras).map(started => Loop.pass(simple, noExtras, started.state, closed :: effects))
    ) ====
      Some((Phase.Ended(EndReason.WindowClosed), List.empty, 0, 0, List.empty))
  }

  def testWorkBeforeClose: Result =
    summary(run(click, Event.WindowClosed(Loop.MainWindow))) ====
      Some((Phase.Ended(EndReason.WindowClosed), List(1), 0, 1, List.empty))

  def testStartFailed: Result =
    Result.all(
      List(StartFailure.WindowNotOpened(Loop.MainWindow, "no display"), StartFailure.FontNotLoaded("no font")).map {
        failure =>
          summary(run(Event.StartFailed(failure), click)) ====
            Some(
              (Phase.Ended(EndReason.StartFailed(failure)), List.empty, 0, 0, List(RuntimeError.StartFailed(failure)))
            )
      }
    )

  def testUnknownWindow: Result =
    summary(run(Event.WindowOpened(other), Event.WindowClosed(other), click)) ====
      Some((Phase.Starting, List(1), 1, 1, List(RuntimeError.UnknownWindow(other), RuntimeError.UnknownWindow(other))))

  def testViewRuns: Property =
    for {
      count <- Gen.int(Range.linear(0, 20)).log("count")
    } yield {
      val calls   = new java.util.concurrent.atomic.AtomicInteger(0)
      val counted = program { model =>
        val _ = calls.incrementAndGet()
        text(model.length.show)
      }
      val inbound = List.fill(count)(Inbound.EffectDone(() => 1, AppFunction.AttemptToMsg))
      val models  = Loop
        .start(counted, window, noExtras)
        .map(started => Loop.pass(counted, noExtras, started.state, inbound).state.model)
      Result.all(List(models.map(_.length) ==== Right(count), calls.get ==== (if (count > 0) 2 else 1)))
    }

  def testMessages: Result = {
    val cause = new RuntimeException("boom")
    val start = List(
      StartError.WrongProtocolVersion(1, 2),
      StartError.ViewFailed(cause),
      StartError.BackendFailed(BackendError.Panicked),
      StartError.StartFailed(StartFailure.FontNotLoaded("no font")),
    ).map(_.message)
    val run   = List(
      RuntimeError.EventsNotDecoded(ProtocolError.InvalidUtf8(3)),
      RuntimeError.MessagesSkipped(List(7, 8)),
      RuntimeError.HandlerNotFound(NodeId(1L)),
      RuntimeError.UnknownWindow(other),
      RuntimeError.StartFailed(StartFailure.WindowNotOpened(other, "no display")),
      RuntimeError.BatchRejected(BackendError.BatchRejected("why")),
      RuntimeError.AppFailed(AppFunction.Update, cause),
      RuntimeError.EffectFailed(cause),
      RuntimeError.DuplicateKey(NodeId(1L), Key("row")),
      RuntimeError.DuplicateKey(NodeId(1L), Key.Number(5L)),
    ).map(_.message)
    val back  = List(
      BackendError.Panicked,
      BackendError.CallbacksNotSet,
      BackendError.InvalidArgument,
      BackendError.WindowNotOpened,
      BackendError.AlreadyStarted,
      BackendError.BatchRejected("why"),
      BackendError.UnknownStatus(77),
    ).map(_.message)
    Result.all(
      List(
        start ==== List(
          "The backend has the protocol version 2, but the runtime needs 1",
          "The view function failed for the first model: java.lang.RuntimeException: boom",
          "The backend stopped a panic",
          "The font did not load: no font",
        ),
        run ==== List(
          "A batch of events is not valid: The string at byte 3 is not valid UTF-8",
          "The runtime does not know the events with these codes: 7, 8",
          "The node 1 has no handler for an event",
          "An event has the unknown window 9",
          "The window 9 did not open: no display",
          "The backend rejected a batch of commands: why",
          "Update of the app failed: java.lang.RuntimeException: boom",
          "An effect failed: java.lang.RuntimeException: boom",
          "2 or more children of the node 1 have the key \"row\". Only the first one keeps it",
          "2 or more children of the node 1 have the key 5. Only the first one keeps it",
        ),
        Result.assert(back.distinct.length === back.length && back.forall(_.nonEmpty)),
      )
    )
  }

}
