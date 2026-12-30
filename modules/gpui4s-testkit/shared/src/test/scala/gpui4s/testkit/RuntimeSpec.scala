package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import scala.annotation.tailrec

/** Runs whole apps with the reference backend.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object RuntimeSpec extends Properties {

  override def tests: List[Test] = List(
    example("the counter: clicks as bytes change the count in the tree", testCounter),
    property("the counter: the tree is equal to view(model) after each message", testCounterMessages),
    property("random elements: the tree is equal to view(model) after each message", testRandomElements),
    property("all clicks of one batch are handled in one pass, with one batch of commands", testOnePass),
    example("a message that changes nothing sends no batch", testNoBatch),
    example("a different protocol version stops the start before the backend starts", testVersion),
    example("a view that fails for the first model stops the start", testFirstViewFails),
    example("an error of the backend at the start is the result of start", testBackendFails),
    example("StartFailed during the start is the result of start, and goes to onError", testStartFailed),
    example("StartFailed after the start goes to onError, and ends the app", testStartFailedLater),
    example("WindowClosed ends the app, and the clicks after it change nothing", testWindowClosed),
    example("a batch that does not decode is reported, and the app continues", testNotDecoded),
    example("a skipped message is reported, and the other events are handled", testSkipped),
    example("a click on a node that was removed is reported, and the app continues", testRemovedNode),
    example(
      "each event of a removed node, or of a node with no handler, is reported, and the app continues",
      testNoHandler
    ),
    example("each event reaches its handler with its data", testNodeEvents),
    property("each move of a batch reaches update with the handler of its node, and view runs one time", testMoves),
    example("an event during a pass is handled after the pass", testEventDuringPass),
    example("a rejected batch is reported one time, and ends the updates", testRejected),
    example("an exception in each function of the app is reported, and the app continues", testAppFails),
    example("an exception of onError is ignored", testOnErrorFails),
    example("the first command starts when the window is open", testInitCommand),
    example("Cmd.attempt gives the result and the failure to its function", testAttempt),
    example("an image that cannot show is reported, and an image that is gone is not", testImageFailed),
    example("Cmd.focus uses the tree after the update, and a handle with no element is reported", testFocus),
    example("Cmd.focus after Cmd.quitNow in the same command sends nothing", testFocusAfterQuit),
    example("Cmd.quit sends Quit one time, and ends the app", testQuit),
    example("Cmd.quit after WindowClosed in the same batch sends nothing", testQuitAfterClose),
    example("50000 effects that finish at once do not overflow the stack", testEffectChain),
    example("a tree with 100000 levels does not overflow the stack", testDeepTree),
    example("rows with keys and memos: the nodes keep their IDs and get their clicks after a move", testRows),
    example("a duplicate key goes to onError once, in the first view and in a later one", testDuplicateKey),
    example("an exception in the function of a memo is reported as one of view, and the old tree stays", testMemoFails),
    example("an exception in the function of a memo of the first view stops the start", testFirstMemoFails),
  )

  private val main: WindowId         = WindowId(1L)
  private val options: WindowOptions = WindowOptions("test", 300.px, 200.px)

  /** Collects the errors of a runtime. */
  final private class Errors {
    private val all: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)

    def add(error: RuntimeError): Unit = {
      val _ = all.updateAndGet(error :: _)
    }

    def toList: List[RuntimeError] = all.get.reverse
  }

  /** A backend whose `start` and `apply` a test can change. */
  final private class ChangedBackend(
    reference: ReferenceBackend,
    version: Int,
    onStart: Backend.Callbacks => Either[BackendError, Unit],
    onApply: () => Either[BackendError, Unit],
  ) extends Backend {
    override def protocolVersion: Int = version

    override def start(config: Array[Byte], callbacks: Backend.Callbacks): Either[BackendError, Unit] =
      reference.start(config, callbacks).flatMap(_ => onStart(callbacks))

    override def apply(batch: Array[Byte]): Either[BackendError, Unit] =
      onApply().flatMap(_ => reference.apply(batch))

    override def wake(): Unit = reference.wake()
  }

  final private case class App(backend: ReferenceBackend, errors: Errors, started: Either[StartError, Unit])

  private def startWith[Model, Msg](
    program: Program[Id, Model, Msg]
  )(backendOf: ReferenceBackend => Backend): App = {
    val reference = ReferenceBackend.create()
    val errors    = new Errors
    App(reference, errors, Runtime.start(program, options, CloseQuestion.default, backendOf(reference))(errors.add))
  }

  /** Starts an app and opens its window. */
  private def open[Model, Msg](program: Program[Id, Model, Msg]): App = {
    val app = startWith(program)(identity)
    app.backend.send(List(Event.WindowOpened(main)))
    app
  }

  private def simple[Model, Msg](first: Model)(
    update: (Msg, Model) => (Model, Cmd[Id, Msg])
  )(view: Model => Element[Msg]): Program[Id, Model, Msg] =
    Program((first, Cmd.none), update, view, _ => Sub.none)

  private def click(node: NodeId): Event =
    Event.Click(node, ClickSource.Mouse, Position(1.px, 1.px), Set.empty, ClickCount(1))

  /** The nodes that listen to clicks and have a text with this label as a child. */
  private def buttons(backend: ReferenceBackend, label: String): List[NodeId] =
    backend.tree.nodes.toList.collect {
      case (id, ReferenceNode.Div(_, listeners, _, children))
           if listeners.contains(EventKind.Click) &&
             children.exists(backend.tree.nodes.get(_).contains(ReferenceNode.Text(label))) =>
        id
    }

  private def clickButton(backend: ReferenceBackend, label: String): Unit =
    backend.send(buttons(backend, label).map(click))

  private def texts(backend: ReferenceBackend): List[String] =
    backend.shape(main).toList.flatMap(_.nodes).collect {
      case TreeShape.Node(_, TreeShape.Content.Text(content)) => content
    }

  /** Asks for all rows of each virtual list, as a backend with a large window does. A row can have a list too. */
  @tailrec
  private def showAllRows(backend: ReferenceBackend): Unit = {
    val short = backend.tree.nodes.collectFirst {
      case (id, ReferenceNode.VirtualList(_, _, _, children, rows)) if children.length =!= rows.count.value => id
    }
    short match {
      case Some(list) =>
        backend.needRows(list, 0, Int.MaxValue, List.empty)
        showAllRows(backend)
      case None => ()
    }
  }

  /** The window shows the element, and the backend has no other node. */
  private def shows[Msg](backend: ReferenceBackend, element: Element[Msg]): Result = {
    val expected = TreeShape.ofView(element)
    Result.all(
      List(
        backend.shape(main) ==== Some(expected),
        backend.tree.nodes.size ==== expected.nodes.length,
        backend.unusedNodes ==== Set.empty[NodeId],
      )
    )
  }

  private def noErrors(app: App): Result =
    Result.all(List(app.started ==== Right(()), app.errors.toList ==== List.empty))

  def testCounter: Result = {
    val app    = open(Counter.program)
    val first  = texts(app.backend)
    val plus   = buttons(app.backend, "+")
    app.backend.sendBytes(EventCodec.encode(plus.map(click)))
    val second = texts(app.backend)
    app.backend.sendBytes(EventCodec.encode(plus.map(click)))
    app.backend.sendBytes(EventCodec.encode(plus.map(click)))
    val third  = texts(app.backend)
    clickButton(app.backend, "-")
    Result.all(
      List(
        noErrors(app),
        plus.length ==== 1,
        first ==== List("Count: 0", "+", "-"),
        second ==== List("Count: 1", "+", "-"),
        third ==== List("Count: 3", "+", "-"),
        texts(app.backend) ==== List("Count: 2", "+", "-"),
        buttons(app.backend, "+") ==== plus,
        app.backend.tree.windows.get(main).map(_.title) ==== Some("test"),
      )
    )
  }

  def testCounterMessages: Property =
    for {
      msgs <- Gen.list(CoreGens.genOf(Counter.Msg.values), Range.linear(0, 30)).log("msgs")
    } yield {
      val app          = open(Counter.program)
      val (_, results) = msgs.foldLeft((Counter.Model(0), List(shows(app.backend, Counter.view(Counter.Model(0)))))) {
        case ((model, results), msg) =>
          val (next, _) = Counter.update[Id](msg, model)
          val label     = msg match {
            case Counter.Msg.Increment => "+"
            case Counter.Msg.Decrement => "-"
          }
          clickButton(app.backend, label)
          (next, shows(app.backend, Counter.view(next)) :: results)
      }
      Result.all(noErrors(app) :: results)
    }

  /** Each message is the index of the next element, so the tree changes from each random element to the next one.
    * The button on top of each element sends the message.
    */
  def testRandomElements: Property =
    for {
      elements <- Gen.list(CoreGens.genElement(3), Range.linear(1, 8)).log("elements")
    } yield {
      def view(index: Int): Element[Int] =
        div(button("next").onClick(-1), elements.lift(index.toLong.toInt).getOrElse(text("end")))
      val app     = open(simple[Int, Int](0)((msg, model) => (if (msg < 0) model + 1 else model, Cmd.none))(view))
      val results = (0 to elements.length).toList.map { index =>
        showAllRows(app.backend)
        val result = shows(app.backend, view(index)).log(s"element ${index.show}")
        app.backend.send(buttons(app.backend, "next").sortBy(_.value).take(1).map(click))
        result
      }
      Result.all(noErrors(app) :: results)
    }

  def testOnePass: Property =
    for {
      count <- Gen.int(Range.linear(1, 50)).log("count")
    } yield {
      val app    = open(Counter.program)
      val before = app.backend.batches
      app.backend.send(List.fill(count)(buttons(app.backend, "+").map(click)).flatten)
      Result.all(
        List(
          noErrors(app),
          texts(app.backend).take(1) ==== List(s"Count: ${count.show}"),
          app.backend.batches - before ==== 1,
        )
      )
    }

  def testNoBatch: Result = {
    val app    = open(simple[Int, Int](0)((_, model) => (model, Cmd.none))(_ => button("a").onClick(1)))
    val before = app.backend.batches
    clickButton(app.backend, "a")
    Result.all(List(noErrors(app), app.backend.batches ==== before))
  }

  def testVersion: Result = {
    val app = startWith(Counter.program)(new ChangedBackend(_, 2, _ => ().asRight, () => ().asRight))
    Result.all(
      List(
        app.started ==== Left(StartError.WrongProtocolVersion(1, 2)),
        app.backend.batches ==== 0,
        app.errors.toList ==== List.empty,
      )
    )
  }

  def testFirstViewFails: Result = {
    val app = startWith(simple[Int, Int](0)((_, model) => (model, Cmd.none))(_ => sys.error("boom")))(identity)
    Result.all(
      List(
        app.started.leftMap(_.message) ====
          Left("The view function failed for the first model: java.lang.RuntimeException: boom"),
        app.backend.batches ==== 0,
      )
    )
  }

  def testBackendFails: Result = {
    val app = startWith(Counter.program)(
      new ChangedBackend(_, ProtocolVersion.Current, _ => BackendError.Panicked.asLeft, () => ().asRight)
    )
    app.started ==== Left(StartError.BackendFailed(BackendError.Panicked))
  }

  private val fontFailure: StartFailure = StartFailure.FontNotLoaded("no font")

  def testStartFailed: Result = {
    val app = startWith(Counter.program)(
      new ChangedBackend(
        _,
        ProtocolVersion.Current,
        callbacks => callbacks.onEvent(EventCodec.encode(List(Event.StartFailed(fontFailure)))).asRight,
        () => ().asRight,
      )
    )
    Result.all(
      List(
        app.started ==== Left(StartError.StartFailed(fontFailure)),
        app.errors.toList ==== List(RuntimeError.StartFailed(fontFailure)),
      )
    )
  }

  def testStartFailedLater: Result = {
    val app    = startWith(Counter.program)(identity)
    app.backend.send(List(Event.StartFailed(fontFailure)))
    val before = app.backend.batches
    clickButton(app.backend, "+")
    Result.all(
      List(
        app.started ==== Right(()),
        app.errors.toList ==== List(RuntimeError.StartFailed(fontFailure)),
        app.backend.batches ==== before,
      )
    )
  }

  def testWindowClosed: Result = {
    val app    = open(Counter.program)
    app.backend.send(List(Event.WindowClosed(main)))
    val before = app.backend.batches
    clickButton(app.backend, "+")
    Result.all(List(noErrors(app), app.backend.batches ==== before))
  }

  def testNotDecoded: Result = {
    val app = open(Counter.program)
    app.backend.sendBytes(Array.empty)
    app.backend.sendBytes(EventCodec.encode(List(Event.WindowOpened(main))).updated(4, 2.toByte))
    clickButton(app.backend, "+")
    Result.all(
      List(
        app.errors.toList ==== List(
          RuntimeError.EventsNotDecoded(ProtocolError.CutOff(4, 0, 0)),
          RuntimeError.EventsNotDecoded(ProtocolError.WrongVersion(2L)),
        ),
        texts(app.backend).take(1) ==== List("Count: 1"),
      )
    )
  }

  def testSkipped: Result = {
    val app     = open(Counter.program)
    val bytes   = EventCodec.encode(buttons(app.backend, "+").map(click))
    // A second message with the unknown operation code 0x7fff and no payload.
    val unknown = bytes.updated(8, 2.toByte) ++ Array[Byte](0xff.toByte, 0x7f, 0, 0, 0, 0)
    app.backend.sendBytes(unknown)
    Result.all(
      List(
        app.errors.toList ==== List(RuntimeError.MessagesSkipped(List(0x7fff))),
        texts(app.backend).take(1) ==== List("Count: 1"),
      )
    )
  }

  /** One event of each kind for this node, with the data of `NodeEvents.simple`. */
  private def eventsOf(node: NodeId): List[Event] = {
    val events = CoreGens.NodeEvents.simple
    List(
      Event
        .Click(node, events.click.source, events.click.position, events.click.modifiers, events.click.count),
      Event.MouseDown(
        node,
        events.mouseDown.button,
        events.mouseDown.position,
        events.mouseDown.modifiers,
        events.mouseDown.count,
      ),
      Event
        .MouseUp(node, events.mouseUp.button, events.mouseUp.position, events.mouseUp.modifiers, events.mouseUp.count),
      Event.MouseMove(node, events.mouseMove.position, events.mouseMove.pressedButton, events.mouseMove.modifiers),
      Event.Hover(node, events.hover),
      Event.Scroll(node, events.scroll.position, events.scroll.delta, events.scroll.modifiers),
      Event.KeyDown(node, events.keyDown.keystroke, events.keyDown.press),
      Event.KeyUp(node, events.keyUp.keystroke),
      Event.Focus(node),
      Event.Blur(node),
    )
  }

  def testNodeEvents: Result = {
    val events = CoreGens.NodeEvents.simple
    val app    = open(
      simple[List[String], String](List.empty)((msg, model) => (msg :: model, Cmd.none)) { model =>
        div(text(model.reverse.mkString(",")))
          .onClickWith(event => Option.when(event === events.click)("click"))
          .onMouseDownWith(event => Option.when(event === events.mouseDown)("down"))
          .onMouseUpWith(event => Option.when(event === events.mouseUp)("up"))
          .onMouseMoveWith(event => Option.when(event === events.mouseMove)("move"))
          .onHoverWith(event => Option.when(event === events.hover)("hover"))
          .onScrollWith(event => Option.when(event === events.scroll)("scroll"))
          .onKeyDownWith(event => Option.when(event === events.keyDown)("keyDown"))
          .onKeyUpWith(event => Option.when(event === events.keyUp)("keyUp"))
          .onFocus("focus")
          .onBlur("blur")
      }
    )
    app.backend.send(eventsOf(NodeId(1L)))
    Result.all(
      List(noErrors(app), texts(app.backend) ==== List("click,down,up,move,hover,scroll,keyDown,keyUp,focus,blur"))
    )
  }

  /** The message n adds the row n, and gives it the focus. A negative one gives the focus to a row and adds none. */
  def testImageFailed: Result = {
    val bytes  = ImageSource.bytes(ImageFormat.Png, ImageBytes(Array[Byte](1, 2, 3)))
    val uri    = ImageSource.uri("https://example.com/a.png")
    val app    = open(simple[Int, Int](0)((msg, _) => (msg, Cmd.none)) { model =>
      val images = if (model === 0) List(img(bytes), img(uri)) else List(img(uri))
      div(button("next").onClick(1) :: images*)
    })
    app.backend.send(List(Event.ImageFailed(ImageId(1L), "broken"), Event.ImageFailed(ImageId(2L), "404")))
    clickButton(app.backend, "next")
    // The first image is gone.
    app.backend.send(List(Event.ImageFailed(ImageId(1L), "late")))
    val errors = app.errors.toList
    Result.all(
      List(
        errors ==== List(RuntimeError.ImageFailed(bytes, "broken"), RuntimeError.ImageFailed(uri, "404")),
        errors.map(_.message) ==== List(
          "The Png image with 3 bytes cannot show: broken",
          "The image https://example.com/a.png cannot show: 404",
        ),
        app.backend.tree.images.values.toList ==== List(uri),
      )
    )
  }

  def testFocus: Result = {
    val app                                  = open(
      Program[Id, List[Int], Int](
        init = (List(1), Cmd.focus(FocusHandle.of(1))),
        update = (msg, model) =>
          if (msg < 0) (model, Cmd.focus(FocusHandle.of(-msg)))
          else (msg :: model, Cmd.focus(FocusHandle.of(msg))),
        view = model =>
          div(model.map(n => div(text(n.show)).trackFocus(FocusHandle.of(n)).key(n)) ::: buttonsFor(List(2, -1, -9))*),
        subscriptions = _ => Sub.none,
      )
    )
    def rowOf(label: String): Option[NodeId] = app.backend.tree.nodes.collectFirst {
      case (id, ReferenceNode.Div(_, listeners, _, children))
           if listeners.isEmpty &&
             children.exists(app.backend.tree.nodes.get(_).contains(ReferenceNode.Text(label))) =>
        id
    }
    List("add 2", "add -1", "add -9").foreach(clickButton(app.backend, _))
    Result.all(
      List(
        app.backend.focused.map(_.some) ==== List(rowOf("1"), rowOf("2"), rowOf("1")),
        app.errors.toList ==== List(RuntimeError.FocusTargetNotFound(FocusHandle.of(9))),
      )
    )
  }

  private def buttonsFor(messages: List[Int]): List[Element[Int]] =
    messages.map(n => button(s"add ${n.show}").onClick(n).key(Key.Number(100L + n)))

  def testFocusAfterQuit: Result = {
    val handle = FocusHandle.of(1)
    val app    = open(
      simple[Int, Int](0)((_, model) => (model, Cmd.quitNow |+| Cmd.focus(handle)))(_ =>
        div(button("+").trackFocus(handle).onClick(1))
      )
    )
    clickButton(app.backend, "+")
    Result.all(List(noErrors(app), app.backend.tree.app ==== AppState.Quit, app.backend.focused ==== List.empty))
  }

  def testNoHandler: Result = {
    val app     = open(simple[Int, Int](0)((msg, model) => (model + msg, Cmd.none)) { model =>
      div(text(model.show), button("+").onClick(1), div)
    })
    val removed = NodeId(99L)
    // It exists and has no handler.
    val silent  = NodeId(1L)
    app.backend.send(eventsOf(removed))
    app.backend.send(eventsOf(silent))
    clickButton(app.backend, "+")
    Result.all(
      List(
        app.errors.toList ==== List.fill(10)(RuntimeError.HandlerNotFound(removed)) :::
          List.fill(10)(RuntimeError.HandlerNotFound(silent)),
        texts(app.backend).take(1) ==== List("1"),
      )
    )
  }

  def testMoves: Property =
    for {
      moves <- Gen
                 .list(
                   for {
                     right <- Gen.boolean
                     x     <- Gen.int(Range.linear(0, 100))
                   } yield (right, x),
                   Range.linear(1, 50),
                 )
                 .log("moves")
    } yield {
      val views  = new AtomicInteger(0)
      val app    = open(simple[List[Int], Int](List.empty)((x, model) => (x :: model, Cmd.none)) { model =>
        val _ = views.incrementAndGet()
        // The handlers are below a `map`, as in a part of an app.
        div(
          text(model.reverse.mkString(",")),
          div.onMouseMove(_.position.x.value.toInt).onScroll(_ => -1).map(_ + 1),
          div.onMouseMove(_.position.x.value.toInt + 1000),
        )
      })
      val nodes  = app
        .backend
        .tree
        .nodes
        .collect {
          case (id, ReferenceNode.Div(_, listeners, _, _)) if listeners.contains(EventKind.MouseMove) => id
        }
        .toList
        .sortBy(_.value)
      val before = views.get
      app
        .backend
        .send(
          moves.flatMap {
            case (right, x) =>
              (if (right) nodes.lastOption else nodes.headOption)
                .map(id => Event.MouseMove(id, Position(x.px, 0.px), None, Set.empty))
                .toList
          }
        )
      Result.all(
        List(
          noErrors(app),
          nodes.length ==== 2,
          texts(app.backend) ==== List(moves.map { case (right, x) => if (right) x + 1000 else x + 1 }.mkString(",")),
          views.get - before ==== 1,
        )
      )
    }

  def testRemovedNode: Result = {
    val app  = open(
      simple[Int, Int](0)((msg, model) => (model + msg, Cmd.none)) { model =>
        val rest = if (model === 0) List(button("once").onClick(1)) else List.empty
        div(text(model.show) :: button("+").onClick(10) :: rest*)
      }
    )
    val once = buttons(app.backend, "once")
    app.backend.send(once.map(click))
    app.backend.send(once.map(click))
    clickButton(app.backend, "+")
    Result.all(
      List(
        once.length ==== 1,
        app.errors.toList ==== once.map(RuntimeError.HandlerNotFound(_)),
        texts(app.backend).take(1) ==== List("11"),
      )
    )
  }

  /** The backend sends 1 more click from inside `apply`, while the runtime is in a pass. */
  def testEventDuringPass: Result = {
    val callbacks               = new AtomicReference(Option.empty[Backend.Callbacks])
    val waiting                 = new AtomicReference(List.empty[Event])
    val log                     = new AtomicReference(List.empty[String])
    def add(line: String): Unit = {
      val _ = log.updateAndGet(line :: _)
    }
    val app                     = startWith(
      simple[Int, Int](0) { (_, model) =>
        add(s"update ${model.show}")
        (model + 1, Cmd.none)
      }(model => div(text(model.show), button("+").onClick(1)))
    )(
      new ChangedBackend(
        _,
        ProtocolVersion.Current,
        started => {
          callbacks.set(started.some)
          ().asRight
        },
        () => {
          add("apply starts")
          val events = waiting.getAndSet(List.empty)
          if (events.nonEmpty) callbacks.get.foreach(_.onEvent(EventCodec.encode(events))) else ()
          add("apply ends")
          ().asRight
        },
      )
    )
    waiting.set(buttons(app.backend, "+").map(click))
    clickButton(app.backend, "+")
    Result.all(
      List(
        noErrors(app),
        log.get.reverse ====
          List("update 0", "apply starts", "apply ends", "update 1", "apply starts", "apply ends"),
        texts(app.backend).take(1) ==== List("2"),
      )
    )
  }

  def testRejected: Result = {
    val error = BackendError.BatchRejected("test")
    val app   = startWith(Counter.program)(
      new ChangedBackend(_, ProtocolVersion.Current, _ => ().asRight, () => error.asLeft)
    )
    clickButton(app.backend, "+")
    clickButton(app.backend, "+")
    Result.all(
      List(
        app.started ==== Right(()),
        app.errors.toList ==== List(RuntimeError.BatchRejected(error)),
        texts(app.backend).take(1) ==== List("Count: 0"),
      )
    )
  }

  private enum Failing {
    case InHandler
    case InUpdate
    case InView
    case InToMsg
    case InEffect
    case Count
  }

  private val failingProgram: Program[Id, (Int, Boolean), Failing] =
    simple[(Int, Boolean), Failing]((0, false)) {
      case (Failing.InHandler | Failing.InToMsg, model) => (model, Cmd.none)
      case (Failing.InUpdate, _) => sys.error("update")
      case (Failing.InView, (count, _)) => ((count, true), Cmd.attempt[Id, Int, Failing](1)(_ => Failing.Count))
      case (Failing.InEffect, model) =>
        (
          model,
          Cmd.effect[Id, Failing](sys.error("effect")) |+| Cmd.attempt[Id, Int, Failing](1)(_ => sys.error("toMsg"))
        )
      case (Failing.Count, (count, _)) => ((count + 1, false), Cmd.none)
    } {
      case (_, true) => sys.error("view")
      case (count, false) =>
        div(
          text(count.show),
          button("handler").onClickWith(_ => sys.error("handler")),
          button("update").onClick(Failing.InUpdate),
          button("view").onClick(Failing.InView),
          button("effect").onClick(Failing.InEffect),
          button("count").onClick(Failing.Count),
        )
    }

  def testAppFails: Result = {
    val app    = open(failingProgram)
    List("handler", "update", "view", "effect", "count").foreach(clickButton(app.backend, _))
    val errors = app.errors.toList.map {
      case RuntimeError.AppFailed(function, cause) => (function.show, cause.getMessage)
      case RuntimeError.EffectFailed(cause) => ("Effect", cause.getMessage)
      case other => ("other", other.message)
    }
    Result.all(
      List(
        errors ==== List(
          ("Handler", "handler"),
          ("Update", "update"),
          ("View", "view"),
          ("Effect", "effect"),
          ("AttemptToMsg", "toMsg"),
        ),
        texts(app.backend).take(1) ==== List("2"),
      )
    )
  }

  def testOnErrorFails: Result = {
    val backend = ReferenceBackend.create()
    val started =
      Runtime.start(Counter.program, options, CloseQuestion.default, backend)(error => sys.error(error.message))
    backend.sendBytes(Array.empty)
    clickButton(backend, "+")
    Result.all(List(started ==== Right(()), texts(backend).take(1) ==== List("Count: 1")))
  }

  def testInitCommand: Result = {
    val program = simple[Int, Int](0)((msg, model) => (model + msg, Cmd.none))(model => text(model.show))
    val app     = startWith(program.copy(init = (0, Cmd.effect(5))))(identity)
    val before  = texts(app.backend)
    app.backend.send(List(Event.WindowOpened(main)))
    Result.all(List(noErrors(app), before ==== List("0"), texts(app.backend) ==== List("5")))
  }

  def testAttempt: Result = {
    val app = open(
      simple[String, String]("") {
        case ("start", _) =>
          val toMsg = (result: Either[Throwable, Int]) => result.fold(_.getMessage, _.show)
          ("", Cmd.attempt[Id, Int, String](7)(toMsg) |+| Cmd.attempt[Id, Int, String](sys.error("boom"))(toMsg))
        case (msg, model) => (s"$model[$msg]", Cmd.none)
      }(model => div(text(model), button("start").onClick("start")))
    )
    clickButton(app.backend, "start")
    Result.all(List(noErrors(app), texts(app.backend).take(1) ==== List("[7][boom]")))
  }

  private val quitting: Program[Id, Int, Int] =
    simple[Int, Int](0)((msg, model) => (model + msg, Cmd.quit |+| Cmd.quit))(model =>
      div(text(model.show), button("quit").onClick(1))
    )

  def testQuit: Result = {
    val app    = open(quitting)
    val before = app.backend.batches
    clickButton(app.backend, "quit")
    clickButton(app.backend, "quit")
    Result.all(
      List(
        noErrors(app),
        app.backend.tree.app ==== AppState.Quit,
        // The change of the text, and `Quit`.
        app.backend.batches - before ==== 2,
        texts(app.backend).take(1) ==== List("1"),
      )
    )
  }

  def testQuitAfterClose: Result = {
    val app    = open(quitting)
    val before = app.backend.batches
    app.backend.send(buttons(app.backend, "quit").map(click) ::: List(Event.WindowClosed(main)))
    Result.all(
      List(noErrors(app), app.backend.tree.app ==== AppState.Open, app.backend.batches ==== before)
    )
  }

  def testEffectChain: Result = {
    val count = 50000
    val app   = open(
      simple[Int, Int](0)((msg, _) => (msg, if (msg < count) Cmd.effect(msg + 1) else Cmd.none))(model =>
        div(text(model.show), button("start").onClick(1))
      )
    )
    clickButton(app.backend, "start")
    Result.all(List(noErrors(app), texts(app.backend).take(1) ==== List(count.show)))
  }

  /** Each level has a `map`, so the handler at the end goes through 100000 functions. */
  def testDeepTree: Result = {
    val depth                             = 100000
    def deep(label: String): Element[Int] =
      (1 to depth).foldLeft[Element[Int]](button(label).onClick(0))((element, _) => div(element.map(_ + 1)))
    def view(model: Int): Element[Int]    =
      if (model > depth) text("end") else deep(model.show)
    val app                               = open(simple[Int, Int](0)((msg, model) => (model + msg, Cmd.none))(view))
    clickButton(app.backend, "0")
    val second                            = texts(app.backend)
    val nodes                             = app.backend.tree.nodes.size
    clickButton(app.backend, depth.show)
    Result.all(
      List(
        noErrors(app),
        second ==== List(depth.show),
        nodes ==== depth + 2,
        texts(app.backend) ==== List("end"),
        app.backend.tree.nodes.size ==== 2,
      )
    )
  }

  /** The model has the rows and the messages of the clicks. A click on a row sends its place and its name. */
  def testRows: Result = {
    final case class Model(rows: List[String], clicks: List[(Int, String)])
    enum Msg {
      case Reverse
      case Click(index: Int, row: String)
    }
    val renders                            = new java.util.concurrent.atomic.AtomicInteger(0)
    def row(name: String): Element[String] = {
      val _ = renders.incrementAndGet()
      button(name).onClick(name)
    }
    val app                                = open(
      simple[Model, Msg](Model(List("a", "b", "c"), List.empty)) {
        case (Msg.Reverse, model) => (model.copy(rows = model.rows.reverse), Cmd.none)
        case (Msg.Click(index, row), model) => (model.copy(clicks = (index, row) :: model.clicks), Cmd.none)
      } { model =>
        div(
          button("reverse").onClick(Msg.Reverse),
          div(model.rows.zipWithIndex.map {
            case (name, index) =>
              memo(name)(row).map(Msg.Click(index, _)).key(Key.from(name).getOrElse(Key("no name")))
          }*),
          text(model.clicks.map { case (index, row) => s"${index.show}$row" }.mkString(",")),
        )
      }
    )
    val before                             = buttons(app.backend, "a")
    clickButton(app.backend, "a")
    clickButton(app.backend, "reverse")
    val after                              = buttons(app.backend, "a")
    clickButton(app.backend, "a")
    Result.all(
      List(
        noErrors(app),
        before.length ==== 1,
        after ==== before,
        texts(app.backend) ==== List("reverse", "c", "b", "a", "2a,0a"),
        renders.get ==== 3,
      )
    )
  }

  /** The last child has the key of its neighbour in the views 0 and 1, and the key of the button in the view 3. */
  def testDuplicateKey: Result = {
    def lastKey(model: Int): Int       = model match {
      case 0 | 1 => 1
      case 3 => 0
      case _ => 2
    }
    def view(model: Int): Element[Int] =
      div(button("next").onClick(1).key(0), text("a").key(1), text(model.show).key(lastKey(model)))
    val app   = startWith(simple[Int, Int](0)((msg, model) => (model + msg, Cmd.none))(view))(identity)
    val first = app.errors.toList
    List.fill(3)("next").foreach(clickButton(app.backend, _))
    val root  = NodeId(1L)
    Result.all(
      List(
        first ==== List(RuntimeError.DuplicateKey(root, Key.Number(1L))),
        app.errors.toList ==== first ::: List(RuntimeError.DuplicateKey(root, Key.Number(0L))),
        texts(app.backend) ==== List("next", "a", "3"),
      )
    )
  }

  private def failingMemo(first: Int): Program[Id, Int, Int] =
    simple[Int, Int](first)((msg, model) => (model + msg, Cmd.none)) { model =>
      div(
        button("next").onClick(1),
        memo(model)(n => if (n === 1) sys.error("memo") else text(n.show)),
      )
    }

  def testMemoFails: Result = {
    val app    = open(failingMemo(0))
    clickButton(app.backend, "next")
    val old    = texts(app.backend)
    val errors = app.errors.toList.map(_.message)
    clickButton(app.backend, "next")
    Result.all(
      List(
        old ==== List("next", "0"),
        errors ==== List("View of the app failed: java.lang.RuntimeException: memo"),
        app.errors.toList.length ==== 1,
        texts(app.backend) ==== List("next", "2"),
      )
    )
  }

  def testFirstMemoFails: Result = {
    val app = startWith(failingMemo(1))(identity)
    Result.all(
      List(
        app.started.leftMap(_.message) ====
          Left("The view function failed for the first model: java.lang.RuntimeException: memo"),
        app.backend.batches ==== 0,
      )
    )
  }

}
