package gpui4s.runtime

import cats.Eq
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*

import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec
import scala.collection.immutable.Queue

/** Runs a [[gpui4s.core.Program]] with a [[Backend]].
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object Runtime {

  /* Scala.js has no `Thread.threadId`, and `getId` is deprecated on Scala Native. A thread is equal only to itself. */
  private given threadEq: Eq[Thread] = Eq.fromUniversalEquals

  /** Opens a window and runs the app in it.
    *
    * On the desktop it returns when the app ends, and on the web it returns at once, as [[Backend.start]] does.
    *
    * The app handles no more messages after its window is closed, after `Cmd.quit`, after the backend rejects a batch
    * of commands, and after a failed start. It then ignores the results and the failures of the effects that still
    * run, and it does not wait for them.
    *
    * @param onError gets each problem that occurs after the start, on the User Interface (UI) thread. It gets the
    *                duplicate keys of the first view before the backend starts. A failed start that
    *                the backend reports with an event goes to `onError` too, because on the web this function can
    *                return before the event. An exception of `onError` is ignored
    */
  def start[F[*]: UnsafeRun, Model, Msg](
    program: Program[F, Model, Msg],
    window: WindowOptions,
    backend: Backend,
  )(onError: RuntimeError => Unit): Either[StartError, Unit] =
    for {
      _      <- Either.cond(
                  backend.protocolVersion === ProtocolVersion.Current,
                  (),
                  StartError.WrongProtocolVersion(ProtocolVersion.Current, backend.protocolVersion),
                )
      first  <- Loop.start(program, window).leftMap(StartError.ViewFailed(_))
      result <- {
        val runner  = new Runner(program, backend, onError, new AtomicReference(first.state))
        // On the desktop, `backend.start` returns when the app ends.
        runner.report(first.errors)
        val started =
          backend.start(CommandCodec.encode(first.commands), Backend.Callbacks(runner.onEvent, () => runner.onWake()))
        // The event `StartFailed` says more than the error of the backend, so it comes first.
        startResult(runner.phase).flatMap(_ => started.leftMap(StartError.BackendFailed(_)))
      }
    } yield result

  private def startResult(phase: Phase): Either[StartError, Unit] = phase match {
    case Phase.Ended(EndReason.StartFailed(failure)) => StartError.StartFailed(failure).asLeft
    case Phase.Ended(EndReason.WindowClosed) | Phase.Ended(EndReason.Quit) | Phase.Ended(EndReason.BatchRejected(_)) |
         Phase.Starting | Phase.Running =>
      ().asRight
  }

  /** The side effects around [[Loop]].
    *
    * Something that arrives during a pass waits in `inbox`, and the same call handles it after the pass.
    * So a chain of messages does not make the stack deeper.
    *
    * The result of an effect can come from each thread. It goes into `inbox`, and `backend.wake` then asks the User
    * Interface (UI) thread to read `inbox`. All other functions run only on the UI thread.
    */
  final private class Runner[F[*]: UnsafeRun, Model, Msg](
    program: Program[F, Model, Msg],
    backend: Backend,
    onError: RuntimeError => Unit,
    state: AtomicReference[LoopState[Model, Msg]],
  ) {
    private val inbox: AtomicReference[Queue[Inbound[Msg]]] = new AtomicReference(Queue.empty)

    /** The thread that handles a pass now. */
    private val passThread: AtomicReference[Option[Thread]] = new AtomicReference(none[Thread])

    def phase: Phase = state.get.phase

    def report(errors: List[RuntimeError]): Unit = errors.foreach(reportOne)

    def onEvent(bytes: Array[Byte]): Unit = {
      put(Inbound.Events(EventCodec.decode(bytes)))
      drain()
    }

    def onWake(): Unit = drain()

    private def put(inbound: Inbound[Msg]): Unit = {
      val _ = inbox.updateAndGet(_.enqueue(inbound))
    }

    /** Each thread can call it. The put comes before the wake, so the UI thread sees the result after the wake.
      * An effect that is done during a pass on the UI thread needs no wake, because `drain` reads `inbox` again.
      */
    private def putResult(result: Inbound[Msg]): Unit = phase match {
      case Phase.Starting | Phase.Running =>
        put(result)
        if (isInPass) () else backend.wake()
      case Phase.Ended(_) => ()
    }

    private def isInPass: Boolean = passThread.get.exists(_ === Thread.currentThread())

    @tailrec
    private def drain(): Unit =
      if (inbox.get.nonEmpty && passThread.get.isEmpty) {
        passThread.set(Thread.currentThread().some)
        pass()
        passThread.set(none)
        drain()
      } else {
        ()
      }

    private def pass(): Unit = {
      val inbound = inbox.getAndSet(Queue.empty)
      val step    = Loop.pass(program, state.get, inbound.toList)
      state.set(step.state)
      report(step.errors)
      send(step.commands)
      step.cmd.actions.iterator.foreach(run)
    }

    private def send(commands: List[Command]): Unit =
      if (commands.nonEmpty) {
        backend.apply(CommandCodec.encode(commands)) match {
          case Right(()) => ()
          case Left(error) =>
            end(EndReason.BatchRejected(error))
            reportOne(RuntimeError.BatchRejected(error))
        }
      } else {
        ()
      }

    private def end(reason: EndReason): Unit =
      state.set(state.get.copy(phase = Phase.Ended(reason)))

    private def run(action: Cmd.Action[F, Msg]): Unit = action match {
      case Cmd.Action.Effect(effect) =>
        UnsafeRun[F].unsafeRunAsync(effect()) {
          case Right(msg) => putResult(Inbound.EffectDone(() => msg))
          case Left(cause) => putResult(Inbound.EffectFailed(cause))
        }
      case Cmd.Action.Attempt(effect, toMsg) =>
        UnsafeRun[F].unsafeRunAsync(effect())(result => putResult(Inbound.EffectDone(() => toMsg(result))))
      case Cmd.Action.Quit() =>
        phase match {
          case Phase.Starting | Phase.Running =>
            end(EndReason.Quit)
            send(List(Command.Quit))
          case Phase.Ended(_) => ()
        }
    }

    private def reportOne(error: RuntimeError): Unit = {
      val _ = Either.catchNonFatal(onError(error))
    }
  }

}
