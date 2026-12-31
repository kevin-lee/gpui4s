package gpui4s.runtime

import cats.Eq
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*

import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import scala.annotation.tailrec
import scala.collection.immutable.Queue

/** Runs a [[gpui4s.core.Program]] with a [[Backend]].
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object Runtime {

  /** The name of a download when the app gives none. */
  private val DownloadName: String = "download"

  /* Scala.js has no `Thread.threadId`, and `getId` is deprecated on Scala Native. A thread is equal only to itself. */
  private given threadEq: Eq[Thread] = Eq.fromUniversalEquals

  /** Opens the main window and runs the app in it.
    *
    * On the desktop it returns when the app ends, and on the web it returns at once, as [[Backend.start]] does.
    *
    * The app handles no more messages after its window is closed, after `Cmd.quit`, after the backend rejects a batch
    * of commands, and after a failed start. It then ignores the results and the failures of the effects that still
    * run, and it does not wait for them. While an effect with `askBeforeClose` runs, a person gets `closeQuestion`
    * before the app ends. After the answer "wait", the app ends when no such effect is left.
    *
    * @param closeQuestion the text of that question
    * @param keyBindings   the keys of the actions for the model
    * @param menus         the menus of the platform for the model
    * @param windows       the extra windows for the model
    * @param onError gets each problem that occurs after the start, on the User Interface (UI) thread. It gets the
    *                duplicate keys of the first view before the backend starts. A failed start that
    *                the backend reports with an event goes to `onError` too, because on the web this function can
    *                return before the event. An exception of `onError` is ignored
    */
  def start[F[*]: UnsafeRun, Model, Msg](
    program: Program[F, Model, Msg],
    window: WindowOptions,
    closeQuestion: CloseQuestion,
    keyBindings: Model => List[KeyBinding],
    menus: Model => List[Menu],
    windows: Model => List[AppWindow[Msg]],
    backend: Backend,
  )(onError: RuntimeError => Unit): Either[StartError, Unit] =
    for {
      _ <- Either.cond(
             backend.protocolVersion === ProtocolVersion.Current,
             (),
             StartError.WrongProtocolVersion(ProtocolVersion.Current, backend.protocolVersion),
           )
      extras = Loop.Extras(keyBindings, menus, windows)
      first  <- Loop.start(program, window, extras).leftMap(StartError.ViewFailed(_))
      result <- {
        val runner   = new Runner(program, closeQuestion, extras, backend, onError, new AtomicReference(first.state))
        // On the desktop, `backend.start` returns when the app ends.
        runner.report(first.errors)
        val commands = runner.adapt(first.commands)
        val started  =
          backend.start(
            CommandCodec.encode(commands),
            Backend.Callbacks(runner.onEvent, () => runner.onWake(), runner.onRequest),
          )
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
    closeQuestion: CloseQuestion,
    extras: Loop.Extras[Model, Msg],
    backend: Backend,
    onError: RuntimeError => Unit,
    state: AtomicReference[LoopState[Model, Msg]],
  ) {
    private val inbox: AtomicReference[Queue[Inbound[Msg]]] = new AtomicReference(Queue.empty)

    /** The missing features that the app knows about. */
    private val reported: AtomicReference[Set[PlatformFeature]] = new AtomicReference(Set.empty)

    /** The thread that handles a pass now. */
    private val passThread: AtomicReference[Option[Thread]] = new AtomicReference(none[Thread])

    def phase: Phase = state.get.phase

    def report(errors: List[RuntimeError]): Unit = errors.foreach(reportOne)

    /** Reports what the platform does not have, and gives the commands that it can do. */
    def adapt(commands: List[Command]): List[Command] = {
      val adapted = MissingFeatures.adapt(backend.missing, reported.get, commands)
      reported.set(adapted.reported)
      report(adapted.errors)
      // The same call of `drain` handles them, or the first event after the start.
      adapted.refused.foreach(id => put(Inbound.WindowRefused(id)))
      adapted.commands
    }

    def onEvent(bytes: Array[Byte]): Unit = {
      put(Inbound.Events(EventCodec.decode(bytes)))
      drain()
    }

    def onWake(): Unit = drain()

    /** The backend draws a frame now, so no pass runs. The answer needs no pass, because it changes no model. */
    def onRequest(bytes: Array[Byte]): Unit = {
      val answer = Loop.answer(state.get, EventCodec.decode(bytes))
      state.set(answer.state)
      send(answer.commands)
      report(answer.errors)
    }

    private def put(inbound: Inbound[Msg]): Unit = {
      val _ = inbox.updateAndGet(_.enqueue(inbound))
    }

    /** Each thread can call it. The put comes before the wake, so the UI thread sees the result after the wake.
      * An effect that is done during a pass on the UI thread needs no wake, because `drain` reads `inbox` again.
      */
    private def putResult(result: Inbound[Msg], work: Option[WorkId]): Unit = phase match {
      case Phase.Starting | Phase.Running =>
        // One change of the queue, so the same pass handles both.
        val _ = inbox.updateAndGet(_.enqueue(result).enqueueAll(work.toList.map(Inbound.WorkDone(_))))
        if (isInPass) () else backend.wake()
      case Phase.Ended(_) => ()
    }

    private def isInPass: Boolean = passThread.get.exists(_ === Thread.currentThread())

    @tailrec
    private def drain(): Unit =
      if (passThread.get.isEmpty) {
        if (inbox.get.nonEmpty) {
          passThread.set(Thread.currentThread().some)
          pass()
          passThread.set(none)
          drain()
        } else {
          settle()
        }
      } else {
        ()
      }

    private def settle(): Unit = {
      val (next, commands) = Loop.settle(state.get, closeQuestion)
      state.set(next)
      send(commands)
    }

    private def pass(): Unit = {
      val inbound         = inbox.getAndSet(Queue.empty)
      val step            = Loop.pass(program, extras, state.get, inbound.toList)
      val (work, actions) = step.state.work.register(step.cmd)
      state.set(step.state.copy(work = work))
      report(step.errors)
      send(step.commands)
      actions.foreach { case (action, id) => run(action, id) }
    }

    private def send(all: List[Command]): Unit = {
      val commands = adapt(all)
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
    }

    private def end(reason: EndReason): Unit =
      state.set(state.get.copy(phase = Phase.Ended(reason)))

    private def run(action: Cmd.Action[F, Msg], work: Option[WorkId]): Unit = action match {
      case Cmd.Action.Effect(effect, _) =>
        start(effect, work) {
          case Right(msg) => Inbound.EffectDone(() => msg, AppFunction.AttemptToMsg)
          case Left(cause) => Inbound.EffectFailed(cause)
        }
      case Cmd.Action.Attempt(effect, toMsg, _) =>
        start(effect, work)(result => Inbound.EffectDone(() => toMsg(result), AppFunction.AttemptToMsg))
      case Cmd.Action.Focus(handle) => focus(handle)
      case Cmd.Action.BringToFront(window) => bringToFront(window)
      case Cmd.Action.ReadClipboard(toMsg) => ask(Requests.Question.Clipboard(toMsg))(Command.ReadClipboard(_))
      case Cmd.Action.WriteClipboard(text) => sendWhileRunning(List(Command.WriteClipboard(text)))
      case Cmd.Action.OpenFiles(options, toMsg) =>
        ask(Requests.Question.Files(toMsg))(Command.ChoosePaths(_, PathKind.Files, options))
      case Cmd.Action.OpenFolders(options, toMsg) =>
        ask(Requests.Question.Paths(toMsg))(Command.ChoosePaths(_, PathKind.Folders, options))
      case Cmd.Action.ReadFile(file, range, toMsg) =>
        val done = once(work)((result: Either[FileReadError, FileContent]) =>
          Inbound.EffectDone(() => toMsg(result), AppFunction.ReadFileToMsg)
        )
        file.kind match {
          case FileKind.Folder => done(FileReadError.IsFolder.asLeft)
          case FileKind.File => backend.files.read(file, range)(done)
        }
      case Cmd.Action.SaveFile(options, content, toMsg, onClose) =>
        backend.files.saving match {
          case FileSaving.ToPath(_) =>
            ask(Requests.Question.Save(content, toMsg, onClose))(Command.ChooseSavePath(_, options))
          case FileSaving.Download(give) =>
            val name = options.name.getOrElse(Runtime.DownloadName)
            saved(work, toMsg)(give(name, content).as(SaveResult.Downloading(name)))
        }
      case Cmd.Action.WriteFile(path, content, toMsg, _) =>
        val done = saved(work, toMsg)
        backend.files.saving match {
          case FileSaving.ToPath(write) => write(path, content, result => done(result.as(SaveResult.Saved(path))))
          // It asks for no path, so no `WriteFile` comes.
          case FileSaving.Download(_) => done(FileSaveError.NotWritten(path.name, "The platform has no paths").asLeft)
        }
      case Cmd.Action.ChooseSavePath(options, toMsg) =>
        // The answer has at most 1 path.
        ask(Requests.Question.Paths(result => toMsg(result.map(_.flatMap(_.headOption)))))(
          Command.ChooseSavePath(_, options)
        )
      case Cmd.Action.Quit() =>
        // `settle` asks the person, or quits when the work is done at once.
        if (state.get.work.isRunning) {
          state.updateAndGet(state => state.copy(work = state.work.copy(quit = MarkedWork.Quit.Requested)))
          ()
        } else {
          quitNow()
        }
      case Cmd.Action.QuitNow() => quitNow()
    }

    /** Only the first result counts, also when an instance breaks its rules: when it calls `onDone` again, or throws.
      * So each effect is done one time.
      */
    private def start[A](effect: () => F[A], work: Option[WorkId])(
      toInbound: Either[Throwable, A] => Inbound[Msg]
    ): Unit = {
      val onDone = once(work)(toInbound)
      Either.catchNonFatal(UnsafeRun[F].unsafeRunAsync(effect())(onDone)) match {
        case Right(()) => ()
        case Left(cause) => onDone(cause.asLeft)
      }
    }

    /** Handles the first call of the result, and ignores each other one. */
    private def once[A](work: Option[WorkId])(toInbound: A => Inbound[Msg]): A => Unit = {
      val isDone = new AtomicBoolean(false)
      result => if (isDone.compareAndSet(false, true)) putResult(toInbound(result), work) else ()
    }

    private def saved(
      work: Option[WorkId],
      toMsg: Either[FileSaveError, SaveResult] => Msg,
    ): Either[FileSaveError, SaveResult] => Unit =
      once(work)(result => Inbound.EffectDone(() => toMsg(result), AppFunction.SaveFileToMsg))

    /** The backend has the commands of the pass already, so it knows the node. */
    private def focus(handle: FocusHandle): Unit = phase match {
      case Phase.Starting | Phase.Running =>
        state.get.tree.focusTarget(handle) match {
          case Some(node) => send(List(Command.FocusNode(node)))
          case None => reportOne(RuntimeError.FocusTargetNotFound(handle))
        }
      case Phase.Ended(_) => ()
    }

    private def bringToFront(window: WindowTarget): Unit = window match {
      case WindowTarget.Main => sendWhileRunning(List(Command.BringWindowToFront(Loop.MainWindow)))
      case WindowTarget.Extra(key) =>
        state.get.windows.ofKey(key) match {
          case Some(Windows.Entry(_, id, _, _, Windows.Status.Shown)) =>
            sendWhileRunning(List(Command.BringWindowToFront(id)))
          // The app got an error for this window.
          case Some(Windows.Entry(_, _, _, _, Windows.Status.Gone)) => ()
          case None =>
            phase match {
              case Phase.Starting | Phase.Running => reportOne(RuntimeError.WindowNotFound(key))
              case Phase.Ended(_) => ()
            }
        }
    }

    /** Sends a question to the backend. Its answer is an event with the same ID. */
    private def ask(question: Requests.Question[Msg])(command: RequestId => Command): Unit = {
      val (requests, id) = state.get.requests.add(question)
      state.set(state.get.copy(requests = requests))
      sendWhileRunning(List(command(id)))
    }

    private def sendWhileRunning(commands: List[Command]): Unit = phase match {
      case Phase.Starting | Phase.Running => send(commands)
      case Phase.Ended(_) => ()
    }

    private def quitNow(): Unit = phase match {
      case Phase.Starting | Phase.Running =>
        end(EndReason.Quit)
        send(List(Command.Quit))
      case Phase.Ended(_) => ()
    }

    private def reportOne(error: RuntimeError): Unit = {
      val _ = Either.catchNonFatal(onError(error))
    }
  }

}
