package gpui4s.runtime

import cats.data.Chain
import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.*
import gpui4s.protocol.*

/** Where an app is in its life.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[gpui4s] enum Phase derives Eq, Show {

  /** The window is not open yet. */
  case Starting
  case Running

  /** The runtime handles no more messages and sends no more commands. */
  case Ended(reason: EndReason)
}

private[gpui4s] enum EndReason derives Eq, Show {
  case WindowClosed

  /** The app used `Cmd.quit`. */
  case Quit
  case StartFailed(failure: StartFailure)
  case BatchRejected(error: BackendError)
}

/** Something that waits for the next pass. */
private[gpui4s] enum Inbound[Msg] {
  case Events(batch: Either[ProtocolError, Batch[Event]])

  /** The result of an effect or of a file. The app's function can throw, so the pass calls it. */
  case EffectDone(toMsg: () => Msg, function: AppFunction)
  case EffectFailed(cause: Throwable)

  /** The platform allows no extra window. */
  case WindowRefused(id: WindowId)

  /** An effect with `askBeforeClose` is done. It comes directly after the result of that effect. */
  case WorkDone(id: WorkId)
}

final private[gpui4s] case class LoopState[Model, Msg](
  phase: Phase,
  model: Model,
  tree: RenderedTree[Msg],
  work: MarkedWork,
  requests: Requests[Msg],
  keyBindings: List[KeyBinding],
  menus: List[Menu],
  windows: Windows[Msg],
)

/** The Model-View-Update (MVU) loop as pure functions. [[Runtime]] does the side effects that they describe.
  *
  * The functions of the app can throw, although they must not. The loop catches that, and gives it as an error.
  */
private[gpui4s] object Loop {

  /** The window that the app has from its start to its end. */
  val MainWindow: WindowId = WindowId(1L)

  /** What an app gives for each model beside the view. */
  final case class Extras[Model, Msg](
    keyBindings: Model => List[KeyBinding],
    menus: Model => List[Menu],
    windows: Model => List[AppWindow[Msg]],
  )

  /** The result of a pass.
    *
    * @param commands go to the backend first, as one batch
    * @param cmd      starts after the commands
    */
  final case class Step[F[*], Model, Msg](
    state: LoopState[Model, Msg],
    commands: List[Command],
    cmd: Cmd[F, Msg],
    errors: List[RuntimeError],
  )

  /** The state before the window is open.
    *
    * @param commands make the first tree and open the window
    */
  final case class Started[Model, Msg](
    state: LoopState[Model, Msg],
    commands: List[Command],
    errors: List[RuntimeError],
  )

  def start[F[*], Model, Msg](
    program: Program[F, Model, Msg],
    window: WindowOptions,
    extras: Extras[Model, Msg],
  ): Either[Throwable, Started[Model, Msg]] = {
    val (model, _) = program.init
    // The functions of the memos are a part of `view`, and `create` calls them.
    Either.catchNonFatal(RenderedTree.create(program.view(model))).map { rendering =>
      val bound = bind(List.empty, List.empty, extras, model)
      val shown = showWindows(rendering.tree, Windows.empty, extras, model)
      val open  = Command.OpenWindow(MainWindow, WindowRole.Main, window, rendering.tree.root)
      Started(
        LoopState(
          Phase.Starting,
          model,
          shown.tree,
          MarkedWork.empty,
          Requests.empty,
          bound.bindings,
          bound.menus,
          shown.windows,
        ),
        rendering.commands ::: open :: shown.commands ::: bound.commands,
        rendering.errors ::: shown.errors ::: bound.errors,
      )
    }
  }

  final private case class Bound(
    bindings: List[KeyBinding],
    menus: List[Menu],
    commands: List[Command],
    errors: List[RuntimeError],
  )

  final private case class ShownWindows[Msg](
    tree: RenderedTree[Msg],
    windows: Windows[Msg],
    commands: List[Command],
    errors: List[RuntimeError],
  )

  /** Opens, changes and closes the extra windows for the model. When a function of the app throws, all of them stay as
    * they are.
    */
  private def showWindows[Model, Msg](
    tree: RenderedTree[Msg],
    windows: Windows[Msg],
    extras: Extras[Model, Msg],
    model: Model,
  ): ShownWindows[Msg] =
    Either.catchNonFatal {
      val wanted = extras.windows(model)
      if (wanted.isEmpty && windows.isEmpty) {
        // Most apps have 1 window.
        ShownWindows(tree, windows, List.empty, List.empty)
      } else {
        val plan      = windows.plan(wanted)
        val rendering = RenderedTree.showWindows(tree, plan.views)
        ShownWindows(
          rendering.tree,
          plan.windows,
          rendering.commands ::: plan.titles,
          plan.errors ::: rendering.errors,
        )
      }
    } match {
      case Right(shown) => shown
      case Left(cause) =>
        ShownWindows(tree, windows, List.empty, List(RuntimeError.AppFailed(AppFunction.Windows, cause)))
    }

  /** The key bindings and the menus for the model. When a function of the app throws, the earlier ones stay. */
  private def bind[Model, Msg](
    oldBindings: List[KeyBinding],
    oldMenus: List[Menu],
    extras: Extras[Model, Msg],
    model: Model,
  ): Bound = {
    val bindings = Either.catchNonFatal(extras.keyBindings(model))
    val menus    = Either.catchNonFatal(extras.menus(model).map(limited(_, 0)))
    Bound(
      bindings.getOrElse(oldBindings),
      menus.getOrElse(oldMenus),
      bindings.toOption.filter(_ =!= oldBindings).map(Command.SetKeyBindings(_)).toList :::
        menus.toOption.filter(_ =!= oldMenus).map(Command.SetMenus(_)).toList,
      bindings.left.toOption.map(RuntimeError.AppFailed(AppFunction.KeyBindings, _)).toList :::
        menus.left.toOption.map(RuntimeError.AppFailed(AppFunction.Menus, _)).toList,
    )
  }

  /** The menu with no submenu below the last level, because the backend rejects such a batch. `Menu.MaxLevels` also limits
    * the recursion.
    */
  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  private def limited(menu: Menu, level: Int): Menu = menu.copy(items = menu.items.flatMap {
    case MenuItem.Submenu(submenu) =>
      if (level < Menu.MaxLevels) List(MenuItem.Submenu(limited(submenu, level + 1))) else List.empty
    case item @ (MenuItem.Separator | MenuItem.Call(_, _, _) | MenuItem.Standard(_, _)) => List(item)
  })

  /** Handles everything that waits: `update` runs for each message, and then `view`, `keyBindings`, `menus` and
    * `windows` run one time.
    *
    * All events of a pass use the handlers of the tree that the user saw.
    */
  def pass[F[*], Model, Msg](
    program: Program[F, Model, Msg],
    extras: Extras[Model, Msg],
    state: LoopState[Model, Msg],
    inbound: List[Inbound[Msg]],
  ): Step[F, Model, Msg] = {
    val start    = Progress[F, Model, Msg](
      state.phase,
      state.model,
      state.work,
      Rendered.Same,
      Cmd.none,
      Chain.empty,
      Map.empty,
      state.tree.fields,
      state.requests,
      state.windows,
    )
    val progress = inbound.flatMap(signals).foldLeft(start)(handle(program, state.tree))
    // The window shows what a person typed, also when `view` fails.
    val tree     = state.tree.copy(fields = progress.fields)
    val next     = state.copy(
      phase = progress.phase,
      model = progress.model,
      tree = tree,
      work = progress.work,
      requests = progress.requests,
      windows = progress.windows,
    )
    (progress.phase, progress.rendered) match {
      case (Phase.Ended(_), _) =>
        // The extra windows are open when the main one goes away.
        val closesOthers = state.phase match {
          case Phase.Starting | Phase.Running => !progress.windows.isEmpty
          case Phase.Ended(_) => false
        }
        Step(next, if (closesOthers) List(Command.Quit) else List.empty, progress.cmd, progress.errors.toList)
      case (Phase.Starting | Phase.Running, Rendered.Same) =>
        Step(next, List.empty, progress.cmd, progress.errors.toList)
      case (Phase.Starting | Phase.Running, Rendered.Old) =>
        val bound = bind(state.keyBindings, state.menus, extras, progress.model)
        val ready = next.copy(keyBindings = bound.bindings, menus = bound.menus)
        Either.catchNonFatal(RenderedTree.update(tree, program.view(progress.model))) match {
          case Right(rendering) =>
            val shown = showWindows(rendering.tree, progress.windows, extras, progress.model)
            Step(
              ready.copy(tree = shown.tree, windows = shown.windows),
              rendering.commands ::: shown.commands ::: bound.commands,
              progress.cmd,
              progress.errors.toList ::: rendering.errors ::: shown.errors ::: bound.errors,
            )
          case Left(cause) =>
            val error = RuntimeError.AppFailed(AppFunction.View, cause)
            Step(ready, bound.commands, progress.cmd, progress.errors.append(error).toList ::: bound.errors)
        }
    }
  }

  /** Tells the backend if a close needs the question, and ends the app when that is due. The runtime calls it when no
    * message waits, so work that is done at once shows no question.
    *
    * @return the new state, and the commands for the backend
    */
  def settle[Model, Msg](
    state: LoopState[Model, Msg],
    closeQuestion: CloseQuestion,
  ): (LoopState[Model, Msg], List[Command]) = state.phase match {
    case Phase.Ended(_) => (state, List.empty)
    case Phase.Starting | Phase.Running =>
      val (question, change) = (state.work.question, state.work.isRunning) match {
        case (MarkedWork.Question.NotSet, true) =>
          (MarkedWork.Question.IsSet, List(Command.SetCloseQuestion(closeQuestion)))
        case (MarkedWork.Question.IsSet, false) => (MarkedWork.Question.NotSet, List(Command.ClearCloseQuestion))
        case (same @ (MarkedWork.Question.NotSet | MarkedWork.Question.IsSet), _) => (same, List.empty)
      }
      val next               = state.copy(
        work = state.work.copy(question = question, quit = MarkedWork.Quit.NotRequested)
      )
      (state.work.isRunning, state.work.quit, state.work.mode) match {
        case (true, MarkedWork.Quit.Requested, _) => (next, change ::: List(Command.AskBeforeQuit))
        case (false, MarkedWork.Quit.Requested, _) | (false, _, MarkedWork.Mode.ClosesWhenDone) =>
          (next.copy(phase = Phase.Ended(EndReason.Quit)), change ::: List(Command.Quit))
        case (true, MarkedWork.Quit.NotRequested, _) |
             (false, MarkedWork.Quit.NotRequested, MarkedWork.Mode.StaysOpen) =>
          (next, change)
      }
  }

  /** The answer to a request of the backend. It has no message and no effect, so the model stays the same. */
  final case class Answer[Model, Msg](
    state: LoopState[Model, Msg],
    commands: List[Command],
    errors: List[RuntimeError],
  )

  /** Answers a request that the backend sends while it draws a frame.
    *
    * It uses the rows and the canvases of the last `view`. When a function of the app throws, the window keeps what it
    * has.
    */
  def answer[Model, Msg](
    state: LoopState[Model, Msg],
    request: Either[ProtocolError, Batch[Event]],
  ): Answer[Model, Msg] = (state.phase, request) match {
    case (Phase.Ended(_), _) => Answer(state, List.empty, List.empty)
    case (Phase.Starting | Phase.Running, Left(error)) =>
      Answer(state, List.empty, List(RuntimeError.EventsNotDecoded(error)))
    case (Phase.Starting | Phase.Running, Right(Batch(events, _))) =>
      events.foldLeft(Answer(state, List.empty, List.empty)) {
        case (answer, Event.RowsNeeded(node, first, count, keep)) =>
          // The sum of the 2 numbers can be larger than an `Int`.
          val range    = Lists.RowRange(first.value, first.value + count.value.min(Int.MaxValue - first.value))
          val answered = Either.catchNonFatal(RenderedTree.showRows(answer.state.tree, node, range, keep.toSet))
          withRendering(answer, node, answered)
        case (answer, Event.CanvasResized(node, width, height)) =>
          // The runtime keeps the size also when the function throws, because the backend does not send it again.
          val tree     = answer.state.tree
          val sized    = tree.copy(canvases = tree.canvases.resized(node, CanvasSize(width.value, height.value)))
          val resized  = answer.copy(state = answer.state.copy(tree = sized))
          val answered = Either.catchNonFatal(RenderedTree.showDrawing(sized, node))
          withRendering(resized, node, answered)
        case (answer, _) => answer
      }
  }

  private def withRendering[Model, Msg](
    answer: Answer[Model, Msg],
    node: NodeId,
    rendering: Either[Throwable, Option[RenderedTree.Rendering[Msg]]],
  ): Answer[Model, Msg] = rendering match {
    case Right(Some(rendering)) =>
      Answer(
        answer.state.copy(tree = rendering.tree),
        answer.commands ::: rendering.commands,
        answer.errors ::: rendering.errors,
      )
    case Right(None) => answer.copy(errors = answer.errors ::: List(RuntimeError.HandlerNotFound(node)))
    case Left(cause) => answer.copy(errors = answer.errors ::: List(RuntimeError.AppFailed(AppFunction.View, cause)))
  }

  /** If the tree still shows the model. */
  private enum Rendered {
    case Same
    case Old
  }

  /** @param handlers the handlers of the nodes that got an event in this pass. The tree of a pass does not change
    * @param fields   the text fields with what a person typed in this pass
    */
  final private case class Progress[F[*], Model, Msg](
    phase: Phase,
    model: Model,
    work: MarkedWork,
    rendered: Rendered,
    cmd: Cmd[F, Msg],
    errors: Chain[RuntimeError],
    handlers: Map[NodeId, Handlers[Msg]],
    fields: Fields,
    requests: Requests[Msg],
    windows: Windows[Msg],
  )

  private enum Signal[Msg] {
    case OfEvent(event: Event)
    case OfEffect(toMsg: () => Msg, function: AppFunction)
    case OfEffectFailure(cause: Throwable)
    case OfWorkDone(id: WorkId)
    case OfRefusedWindow(id: WindowId)
    case OfError(error: RuntimeError)
  }

  private def signals[Msg](inbound: Inbound[Msg]): List[Signal[Msg]] = inbound match {
    case Inbound.Events(Left(error)) => List(Signal.OfError(RuntimeError.EventsNotDecoded(error)))
    case Inbound.Events(Right(Batch(events, skipped))) =>
      Option
        .when(skipped.nonEmpty)(Signal.OfError[Msg](RuntimeError.MessagesSkipped(skipped)))
        .toList ::: events.map(Signal.OfEvent(_))
    case Inbound.EffectDone(toMsg, function) => List(Signal.OfEffect(toMsg, function))
    case Inbound.EffectFailed(cause) => List(Signal.OfEffectFailure(cause))
    case Inbound.WorkDone(id) => List(Signal.OfWorkDone(id))
    case Inbound.WindowRefused(id) => List(Signal.OfRefusedWindow(id))
  }

  private def handle[F[*], Model, Msg](program: Program[F, Model, Msg], tree: RenderedTree[Msg])(
    progress: Progress[F, Model, Msg],
    signal: Signal[Msg],
  ): Progress[F, Model, Msg] = (progress.phase, signal) match {
    case (_, Signal.OfError(error)) => fail(progress, error)
    case (_, Signal.OfWorkDone(id)) => progress.copy(work = progress.work.done(id))
    case (
           Phase.Ended(_),
           Signal.OfEvent(_) | Signal.OfEffect(_, _) | Signal.OfEffectFailure(_) | Signal.OfRefusedWindow(_)
         ) =>
      progress
    case (Phase.Starting | Phase.Running, Signal.OfRefusedWindow(id)) => windowGone(program, progress, id)
    case (Phase.Starting | Phase.Running, Signal.OfEvent(event)) => handleEvent(program, tree, progress, event)
    case (Phase.Starting | Phase.Running, Signal.OfEffect(toMsg, function)) =>
      callApp(program, progress, function)(toMsg())
    case (Phase.Starting | Phase.Running, Signal.OfEffectFailure(cause)) =>
      fail(progress, RuntimeError.EffectFailed(cause))
  }

  private def handleEvent[F[*], Model, Msg](
    program: Program[F, Model, Msg],
    tree: RenderedTree[Msg],
    progress: Progress[F, Model, Msg],
    event: Event,
  ): Progress[F, Model, Msg] = event match {
    case Event.Click(node, source, position, modifiers, count) =>
      handleNodeEvent(program, tree, progress, node, ClickEvent(source, position, modifiers, count))(_.click)
    case Event.MouseDown(node, button, position, modifiers, count) =>
      handleNodeEvent(program, tree, progress, node, MouseDownEvent(button, position, modifiers, count))(_.mouseDown)
    case Event.MouseUp(node, button, position, modifiers, count) =>
      handleNodeEvent(program, tree, progress, node, MouseUpEvent(button, position, modifiers, count))(_.mouseUp)
    case Event.MouseMove(node, position, pressed, modifiers) =>
      handleNodeEvent(program, tree, progress, node, MouseMoveEvent(position, pressed, modifiers))(_.mouseMove)
    case Event.Hover(node, hover) =>
      handleNodeEvent(program, tree, progress, node, hover)(_.hover)
    case Event.Scroll(node, position, delta, modifiers) =>
      handleNodeEvent(program, tree, progress, node, ScrollEvent(position, delta, modifiers))(_.scroll)
    case Event.KeyDown(node, keystroke, press) =>
      handleNodeEvent(program, tree, progress, node, KeyDownEvent(keystroke, press))(_.keyDown)
    case Event.KeyUp(node, keystroke) =>
      handleNodeEvent(program, tree, progress, node, KeyUpEvent(keystroke))(_.keyUp)
    case Event.Focus(node) =>
      handleNodeEvent(program, tree, progress, node, ())(_.focus.map(msg => _ => msg.some))
    case Event.Blur(node) =>
      handleNodeEvent(program, tree, progress, node, ())(_.blur.map(msg => _ => msg.some))
    case Event.TextChanged(node, revision, text) =>
      if (progress.fields.contains(node)) {
        // `view` must run also with no message, because the field must show the text of the model again.
        val typed = progress.copy(fields = progress.fields.typed(node, revision, text), rendered = Rendered.Old)
        handleNodeEvent(program, tree, typed, node, text)(_.textChanged.getOrElse((_: String) => none[Msg]).some)
      } else {
        fail(progress, RuntimeError.HandlerNotFound(node))
      }
    case Event.ActionCalled(node, action) =>
      handleNodeEvent(program, tree, progress, node, ())(_.actions.get(action).map(msg => _ => msg.some))
    case Event.Dismissed(node) =>
      handleNodeEvent(program, tree, progress, node, ())(_.dismiss.map(msg => _ => msg.some))
    case Event.Dropped(target, source, position, bounds, modifiers) =>
      tree.handlers(source).flatMap(_.drag) match {
        case Some(dragged) => drop(program, tree, progress, target, dragged, DropEvent(position, bounds, modifiers))
        case None => fail(progress, RuntimeError.HandlerNotFound(source))
      }
    case Event.FilesDropped(target, files, position, bounds, modifiers) =>
      val dragged = DragSource(DragType.files, files)
      drop(program, tree, progress, target, dragged, DropEvent(position, bounds, modifiers))
    // It is a request, and `answer` handles it.
    case Event.CanvasResized(node, _, _) => fail(progress, RuntimeError.HandlerNotFound(node))
    case Event.RowsNeeded(node, _, _, _) => fail(progress, RuntimeError.HandlerNotFound(node))
    case Event.ClipboardRead(request, result) =>
      answerQuestion(program, progress, request, result, AppFunction.ReadClipboardToMsg) {
        case Requests.Question.Clipboard(toMsg) => toMsg.some
        case Requests.Question.Files(_) | Requests.Question.Paths(_) | Requests.Question.Save(_, _, _) => none
      }
    case Event.FilesChosen(request, result) =>
      answerQuestion(program, progress, request, result, AppFunction.FileDialogToMsg) {
        case Requests.Question.Files(toMsg) => toMsg.some
        case Requests.Question.Clipboard(_) | Requests.Question.Paths(_) | Requests.Question.Save(_, _, _) => none
      }
    case Event.PathsChosen(request, result) =>
      progress.requests.take(request) {
        case Requests.Question.Save(content, toMsg, onClose) => (content, toMsg, onClose).some
        case Requests.Question.Clipboard(_) | Requests.Question.Files(_) | Requests.Question.Paths(_) => none
      } match {
        case Some((requests, (content, toMsg, onClose))) =>
          placeChosen(program, progress.copy(requests = requests), result, content, toMsg, onClose)
        case None =>
          answerQuestion(program, progress, request, result, AppFunction.FileDialogToMsg) {
            case Requests.Question.Paths(toMsg) => toMsg.some
            case Requests.Question.Clipboard(_) | Requests.Question.Files(_) | Requests.Question.Save(_, _, _) => none
          }
      }
    case Event.WindowOpened(MainWindow) =>
      progress.phase match {
        case Phase.Starting =>
          val (_, cmd) = program.init
          progress.copy(phase = Phase.Running, cmd = progress.cmd |+| cmd)
        case Phase.Running | Phase.Ended(_) => progress
      }
    case Event.WindowClosed(MainWindow) => progress.copy(phase = Phase.Ended(EndReason.WindowClosed))
    case Event.CloseDelayed => progress.copy(work = progress.work.copy(mode = MarkedWork.Mode.ClosesWhenDone))
    case Event.ImageFailed(id, message) =>
      // An image that went away in the meantime needs no report.
      tree.images.sourceOf(id).fold(progress)(source => fail(progress, RuntimeError.ImageFailed(source, message)))
    case Event.WindowOpened(id) => ifKnown(progress, id)(progress)
    case Event.WindowClosed(id) => ifKnown(progress, id)(windowGone(program, progress, id))
    case Event.WindowCloseRequested(id) =>
      ifKnown(progress, id)(
        shownWindow(progress, id).fold(progress)(window => update(program, progress, window.onClose))
      )
    case Event.WindowNotOpened(id, message) =>
      ifKnown(progress, id) {
        val failed = shownWindow(progress, id).fold(progress) { window =>
          fail(progress, RuntimeError.WindowNotOpened(window.key, message))
        }
        windowGone(program, failed, id)
      }
    case Event.StartFailed(failure) =>
      fail(progress.copy(phase = Phase.Ended(EndReason.StartFailed(failure))), RuntimeError.StartFailed(failure))
  }

  /** An event for a window that the runtime closed in the meantime changes nothing. */
  private def ifKnown[F[*], Model, Msg](progress: Progress[F, Model, Msg], id: WindowId)(
    known: => Progress[F, Model, Msg]
  ): Progress[F, Model, Msg] =
    if (progress.windows.isKnown(id)) known else fail(progress, RuntimeError.UnknownWindow(id))

  private def shownWindow[F[*], Model, Msg](
    progress: Progress[F, Model, Msg],
    id: WindowId,
  ): Option[Windows.Entry[Msg]] =
    progress.windows.ofId(id).filter(_.status === Windows.Status.Shown)

  /** An extra window went away, and the app did not ask for it. The app gets the message, so its model can drop the window
    * too. `view` runs also when `update` throws, because the nodes of the window must go away.
    */
  private def windowGone[F[*], Model, Msg](
    program: Program[F, Model, Msg],
    progress: Progress[F, Model, Msg],
    id: WindowId,
  ): Progress[F, Model, Msg] =
    shownWindow(progress, id).fold(progress) { window =>
      update(
        program,
        progress.copy(windows = progress.windows.gone(id), rendered = Rendered.Old),
        window.onClose,
      )
    }

  /** With a place, `Cmd.saveFile` continues and writes the content. */
  private def placeChosen[F[*], Model, Msg](
    program: Program[F, Model, Msg],
    progress: Progress[F, Model, Msg],
    result: Either[FileDialogError, Option[List[FilePath]]],
    content: FileContent,
    toMsg: Either[FileSaveError, SaveResult] => Msg,
    onClose: Cmd.OnClose,
  ): Progress[F, Model, Msg] = {
    def finish(result: Either[FileSaveError, SaveResult]): Progress[F, Model, Msg] =
      callApp(program, progress, AppFunction.SaveFileToMsg)(toMsg(result))

    result.map(_.flatMap(_.headOption)) match {
      case Right(Some(path)) =>
        progress.copy(cmd = progress.cmd |+| Cmd(Chain.one(Cmd.Action.WriteFile(path, content, toMsg, onClose))))
      case Right(None) => finish(SaveResult.Cancelled.asRight)
      case Left(error) => finish(FileSaveError.NoPlace(error).asLeft)
    }
  }

  private def callApp[F[*], Model, Msg](
    program: Program[F, Model, Msg],
    progress: Progress[F, Model, Msg],
    function: AppFunction,
  )(toMsg: => Msg): Progress[F, Model, Msg] = Either.catchNonFatal(toMsg) match {
    case Right(msg) => update(program, progress, msg)
    case Left(cause) => fail(progress, RuntimeError.AppFailed(function, cause))
  }

  private def answerQuestion[F[*], Model, Msg, A](
    program: Program[F, Model, Msg],
    progress: Progress[F, Model, Msg],
    request: RequestId,
    answer: A,
    function: AppFunction,
  )(select: Requests.Question[Msg] => Option[A => Msg]): Progress[F, Model, Msg] =
    progress.requests.take(request)(select) match {
      case Some((requests, toMsg)) =>
        callApp(program, progress.copy(requests = requests), function)(toMsg(answer))
      case None => fail(progress, RuntimeError.UnknownRequest(request))
    }

  /** The backend knows only the name of a kind, so the runtime also compares the kinds. */
  private def drop[F[*], Model, Msg](
    program: Program[F, Model, Msg],
    tree: RenderedTree[Msg],
    progress: Progress[F, Model, Msg],
    target: NodeId,
    dragged: DragSource[?],
    event: DropEvent,
  ): Progress[F, Model, Msg] = {
    val hasOtherKind = tree.handlers(target).exists { handlers =>
      handlers.drops.exists(_.dragType.name === dragged.dragType.name) &&
      !handlers.drops.exists(_.dragType.isSame(dragged.dragType))
    }
    if (hasOtherKind)
      fail(progress, RuntimeError.DragTypesDiffer(dragged.dragType.name))
    else
      handleNodeEvent(program, tree, progress, target, event) { handlers =>
        handlers.drops.find(_.dragType.isSame(dragged.dragType)).map(handler => handler.accept(dragged, _).flatten)
      }
  }

  private def handleNodeEvent[F[*], Model, Msg, E](
    program: Program[F, Model, Msg],
    tree: RenderedTree[Msg],
    progress: Progress[F, Model, Msg],
    node: NodeId,
    event: E,
  )(select: Handlers[Msg] => Option[E => Option[Msg]]): Progress[F, Model, Msg] = {
    val handlers = progress.handlers.get(node).orElse(tree.handlers(node)).getOrElse(Handlers.none)
    val next     = progress.copy(handlers = progress.handlers.updated(node, handlers))
    select(handlers) match {
      case Some(handler) =>
        Either.catchNonFatal(handler(event)) match {
          case Right(msg) => msg.fold(next)(update(program, next, _))
          case Left(cause) => fail(next, RuntimeError.AppFailed(AppFunction.Handler, cause))
        }
      case None => fail(next, RuntimeError.HandlerNotFound(node))
    }
  }

  private def update[F[*], Model, Msg](
    program: Program[F, Model, Msg],
    progress: Progress[F, Model, Msg],
    msg: Msg,
  ): Progress[F, Model, Msg] =
    Either.catchNonFatal(program.update(msg, progress.model)) match {
      case Right((model, cmd)) =>
        progress.copy(model = model, rendered = Rendered.Old, cmd = progress.cmd |+| cmd)
      case Left(cause) => fail(progress, RuntimeError.AppFailed(AppFunction.Update, cause))
    }

  private def fail[F[*], Model, Msg](
    progress: Progress[F, Model, Msg],
    error: RuntimeError,
  ): Progress[F, Model, Msg] =
    progress.copy(errors = progress.errors.append(error))

}
