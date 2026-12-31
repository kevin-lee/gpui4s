package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.core.{CoreGens, Layer}
import gpui4s.protocol.*
import gpui4s.runtime.*
import gpui4s.testkit.TreeShape
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.{AtomicLong, AtomicReference}
import scala.annotation.tailrec
import scala.concurrent.duration.*

/** Runs the `native/` backend with the Rust shim, in GPUI test windows that need no display.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object NativeBackendSpec extends Properties {

  override def tests: List[Test] = List(
    example("the shim has the protocol version of the runtime", testVersion),
    example("the first command waits for WindowOpened, and its message changes the window", testFirstCommand),
    example("a batch from inside a click callback draws the window again", testClick),
    property("random elements: the window shows view(model) after each click", testRandomElements),
    example("a tooltip that is a row of a list: the window shows view(model)", testTooltipRow),
    example("a popup inside a popup over the next button: the window shows view(model)", testInnerPopup),
    example("a row with a key and a memo keeps its node after a move, and gets its click", testMovedRow),
    example("closing the window sends WindowClosed and ends the app", testClose),
    example("Cmd.quit ends the app", testQuit),
    example("a quit of the process sends WindowClosed first", testQuitProcess),
    example("a batch that is not valid gives the reason of the shim", testRejected),
    example("a first batch that is not valid is the result of start", testRejectedStart),
    example("apply before the start gives NotRunning", testNotRunning),
    example("an exception in the event callback does not go into the shim", testException),
    example("an exception in the wake callback does not go into the shim", testWakeException),
    example("a Rust panic does not cross the boundary", testPanic),
    example("a test does not run on the main thread, and the callback runs on its thread", testThread),
    example("the callback allocates and runs a garbage collection inside the @blocking call", testGcInCallback),
    example("a second thread runs garbage collections while this thread is inside the shim", testSecondThread),
  )

  final private class TestApp[Model, Msg](
    override val program: Program[Id, Model, Msg],
    errors: AtomicReference[List[RuntimeError]],
  ) extends AppEntry[Id, Model, Msg] {
    override def window: WindowOptions              = WindowOptions.titled("test")
    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }
  }

  private def noErrors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty[RuntimeError])

  private def counter(update: (Int, Int) => (Int, Cmd[Id, Int]), first: Cmd[Id, Int]): Program[Id, Int, Int] =
    Program(
      init = (0, first),
      update = update,
      view = count => div(text(s"Count: ${count.show}"), button("+").p(10.px).onClick(1)),
      subscriptions = _ => Sub.none,
    )

  private def add(msg: Int, model: Int): (Int, Cmd[Id, Int]) = (model + msg, Cmd.none)

  private def run[Msg, Model](program: Program[Id, Model, Msg])(test: HeadlessApp => Result): Result =
    runWith(program)(_ => true)(test)

  /** The random images are broken, and their addresses do not exist. */
  private def runWithBrokenImages[Msg, Model](
    program: Program[Id, Model, Msg]
  )(test: HeadlessApp => Result): Result =
    runWith(program) {
      case RuntimeError.ImageFailed(_, _) => false
      case _ => true
    }(test)

  private def runWith[Msg, Model](
    program: Program[Id, Model, Msg]
  )(isProblem: RuntimeError => Boolean)(test: HeadlessApp => Result): Result = {
    val errors = noErrors
    val result = HeadlessApp.run(new TestApp(program, errors)) { app =>
      Result.all(List(app.started ==== Right(()), test(app), Result.assert(app.treesAgree).log("the trees differ")))
    }
    result.and(errors.get.filter(isProblem) ==== List.empty)
  }

  def testVersion: Result = HeadlessBackend.create().protocolVersion ==== ProtocolVersion.Current

  def testFirstCommand: Result =
    run(counter(add, Cmd.effect[Id, Int](5)))(_.drawnTexts ==== List("Count: 5", "+"))

  def testClick: Result = run(counter(add, Cmd.none)) { app =>
    val before  = app.drawnTexts
    val clicked = app.click("+")
    Result.all(
      List(before ==== List("Count: 0", "+"), clicked ==== Right(()), app.drawnTexts ==== List("Count: 1", "+"))
    )
  }

  private def textsOf(shape: TreeShape): List[String] =
    shape.nodes.collect {
      case TreeShape.Node(_, TreeShape.Content.Text(content), _, _) => content
      // The window has one line for it.
      case TreeShape.Node(_, TreeShape.Content.TextField(_, _, _, text, placeholder), _, _) =>
        if (text.isEmpty) placeholder else text.replace('\n', ' ')
    }

  private def textsOfCanvases(shape: TreeShape): List[String] =
    shape
      .nodes
      .collect { case TreeShape.Node(_, TreeShape.Content.Canvas(_, _, _, drawing), _, _) => drawing }
      .flatten
      .collect { case Paint.Text(content, _, _, _, _) => content }

  /** The shape without some nodes and everything below them.
    *
    * @param isGone gets the parent of the node, and the node. The root has no parent
    */
  private def without(shape: TreeShape)(isGone: (Option[TreeShape.Node], TreeShape.Node) => Boolean): TreeShape = {
    val (_, _, nodes) =
      shape.nodes.foldLeft((none[Int], List.empty[TreeShape.Node], List.empty[TreeShape.Node])) {
        case ((Some(gone), around, nodes), node) if node.depth > gone => (gone.some, around, nodes)
        case ((_, around, nodes), node) =>
          val parents = around.dropWhile(_.depth >= node.depth)
          if (isGone(parents.headOption, node)) (node.depth.some, parents, nodes)
          else (none, node :: parents, node :: nodes)
      }
    TreeShape(nodes.reverse)
  }

  private def isList(node: TreeShape.Node): Boolean = node.content match {
    case TreeShape.Content.VirtualList(_, _, _, _, _, _) => true
    case TreeShape.Content.Div(_, _, _) | TreeShape.Content.Text(_) | TreeShape.Content.Img(_, _, _, _, _) |
         TreeShape.Content.Svg(_, _, _, _) | TreeShape.Content.TextField(_, _, _, _, _) |
         TreeShape.Content.Canvas(_, _, _, _) =>
      false
  }

  /** A tooltip shows only while the mouse stays over its element. As a row of a list, it is a normal `div`. */
  private def isHiddenTooltip(parent: Option[TreeShape.Node], node: TreeShape.Node): Boolean =
    node.presentation.layer === Layer.Tooltip && !parent.exists(isList)

  /** A random element has at most this number of popups inside each other. */
  private val RandomDepth: Int = 3

  /** An inner popup is on top of each popup with fewer popups around it. So this one is on top of all popups of a random
    * element.
    */
  private def onTop(element: Element[Int]): Element[Int] =
    (0 to RandomDepth).foldLeft(element)((inner, _) => popup(Placement.at(Position(0.px, 0.px)))(inner))

  def testRandomElements: Property =
    for {
      elements <- Gen.list(CoreGens.genElement(RandomDepth), Range.linear(1, 5)).log("elements")
    } yield showsEach(elements)

  /** Issue #51: the row is a normal `div`, so it shows with no mouse over it. */
  def testTooltipRow: Result = {
    val list = virtualList(Vector(0), 20.px)(index => index)(_ => tooltip(text("row"))).w(100.px).h(100.px)
    Result.all(
      List(
        run(Program[Id, Int, Int]((0, Cmd.none), (msg, _) => (msg, Cmd.none), _ => list, _ => Sub.none))(
          _.drawnTexts ==== List("row")
        ),
        showsEach(List(list)),
      )
    )
  }

  /** Issue #51: the inner popup is on top of each popup that is not inside another one. */
  def testInnerPopup: Result = {
    val corner = popup(Placement.at(Position(0.px, 0.px)))
    showsEach(List(corner(corner.w(300.px).h(200.px)(text("inner")))))
  }

  /** The button over each element shows the next one.
    *
    * A list with random sizes can be outside the window, or can show some of its rows. So the window shows all texts
    * outside of the lists, and in the lists only texts of the tree. `VirtualListHeadlessSpec` checks which rows show. A
    * canvas can have no size, so it is the same for its texts.
    */
  private def showsEach(elements: List[Element[Int]]): Result = {
    def view(index: Int): Element[Int]        =
      div(
        elements.lift(index).getOrElse(text("end")).map(_ => 0),
        // A popup of the element can cover the window.
        onTop(button("next button").w(200.px).h(50.px).onClick(-1)),
      )
    def lines(shape: TreeShape): List[String] = textsOf(shape).flatMap(_.split("\n")).filter(_.nonEmpty)

    runWithBrokenImages(
      Program[Id, Int, Int](
        (0, Cmd.none),
        (msg, model) => (if (msg < 0) model + 1 else model, Cmd.none),
        view,
        _ => Sub.none
      )
    ) { app =>
      Result.all(
        (0 to elements.length).toList.flatMap { index =>
          val whole   = TreeShape.ofView(view(index))
          val visible = without(TreeShape.ofView(view(index)))(isHiddenTooltip)
          val outside = lines(without(visible)((_, node) => isList(node)))
          val current = app.shape.getOrElse(whole)
          val canvas  = textsOfCanvases(current).flatMap(_.split("\n"))
          val drawn   = app.drawnTexts
          val shows   =
            if (outside === lines(visible) && textsOfCanvases(whole).isEmpty) drawn ==== outside
            else
              Result.all(
                List(
                  outside.diff(drawn) ==== List.empty,
                  drawn.filter(_.nonEmpty).diff(lines(current) ::: canvas) ==== List.empty,
                )
              )
          List(shows, app.click("next button") ==== Right(()))
        }
      )
    }
  }

  /** A row sends its place and its name, so a click shows the node, the handler and the function around the memo. */
  def testMovedRow: Result = {
    def row(name: String): Element[String] = button(name).w(200.px).h(30.px).onClick(name)
    val program                            = Program[Id, (List[String], String), String](
      init = ((List("a", "b", "c"), "none"), Cmd.none),
      update = {
        case ("rotate", (names, clicked)) => ((names.drop(1) ::: names.take(1), clicked), Cmd.none)
        case (clicked, (names, _)) => ((names, clicked), Cmd.none)
      },
      view = {
        case (names, clicked) =>
          div(
            button("rotate").w(200.px).h(30.px).onClick("rotate"),
            div(names.zipWithIndex.map {
              case (name, index) =>
                memo(name)(row).map(name => s"${index.show}$name").key(Key.from(name).getOrElse(Key("no name")))
            }*),
            text(clicked),
          )
      },
      subscriptions = _ => Sub.none,
    )
    run(program) { app =>
      val before  = app.button("a")
      val rotated = app.click("rotate")
      val after   = app.button("a")
      val order   = app.drawnTexts
      val clicked = after.map(app.clickNode(_))
      Result.all(
        List(
          Result.assert(before.isDefined),
          rotated ==== Right(()),
          after ==== before,
          order ==== List("rotate", "b", "c", "a", "none"),
          clicked ==== Some(Right(())),
          app.drawnTexts ==== List("rotate", "b", "c", "a", "2a"),
        )
      )
    }
  }

  def testClose: Result = run(counter(add, Cmd.none)) { app =>
    val before = app.hasEnded
    val closed = app.closeWindow()
    Result.all(List(before ==== false, closed ==== Right(()), app.hasEnded ==== true))
  }

  def testQuit: Result =
    run(counter((msg, model) => (model + msg, Cmd.quit), Cmd.none)) { app =>
      val clicked = app.click("+")
      Result.all(List(clicked ==== Right(()), app.hasEnded ==== true))
    }

  /** A backend with no runtime, so that a test sees the events and sends its own batches. */
  private def withBackend(config: List[Command], onEvent: HeadlessBackend => Event => Unit)(
    test: (HeadlessBackend, Either[BackendError, Unit]) => Result
  ): Result = withCallbacks(config, onEvent, () => ())(test)

  private def withCallbacks(config: List[Command], onEvent: HeadlessBackend => Event => Unit, onWake: () => Unit)(
    test: (HeadlessBackend, Either[BackendError, Unit]) => Result
  ): Result = {
    val backend = HeadlessBackend.create()
    val started = backend.start(
      CommandCodec.encode(config),
      Backend.Callbacks(
        bytes => EventCodec.decode(bytes).foreach(_.messages.foreach(onEvent(backend))),
        onWake,
        _ => (),
      ),
    )
    try test(backend, started)
    finally {
      val _ = ShimTestC.end()
    }
  }

  private val root: NodeId   = NodeId(1L)
  private val main: WindowId = WindowId(1L)

  /** A window that is one large button. */
  private val buttonWindow: List[Command] = List(
    Command.CreateNode(root, NodeKind.Div),
    Command.SetListeners(root, Set(EventKind.Click)),
    Command.OpenWindow(main, WindowRole.Main, WindowOptions.titled("test"), root),
  )

  private def clickRoot(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.click(root.value))

  private def ignore(event: Event): Unit = ()

  def testQuitProcess: Result = {
    val events = new AtomicReference(List.empty[Event])
    withBackend(
      buttonWindow,
      _ =>
        event => {
          val _ = events.updateAndGet(event :: _)
        },
    ) { (_, started) =>
      val quit = HeadlessBackend.result(ShimTestC.quit())
      Result.all(
        List(
          started ==== Right(()),
          quit ==== Right(()),
          events.get.reverse ==== List(Event.WindowOpened(main), Event.WindowClosed(main)),
        )
      )
    }
  }

  def testRejected: Result = withBackend(buttonWindow, _ => ignore) { (backend, started) =>
    val before   = HeadlessBackend.shimTree
    val rejected = backend.apply(CommandCodec.encode(List(Command.Quit, Command.SetText(NodeId(-9L), "é"))))
    Result.all(
      List(
        started ==== Right(()),
        rejected ==== Left(BackendError.BatchRejected("The node -9 does not exist")),
        HeadlessBackend.shimTree ==== before,
      )
    )
  }

  def testRejectedStart: Result = withBackend(List(Command.RemoveNode(root)), _ => ignore) { (_, started) =>
    started ==== Left(BackendError.BatchRejected("The node 1 does not exist"))
  }

  def testNotRunning: Result = {
    val _ = ShimTestC.end()
    HeadlessBackend.create().apply(CommandCodec.encode(List.empty)) ==== Left(BackendError.NotRunning)
  }

  @SuppressWarnings(Array("org.wartremover.warts.Throw"))
  def testException: Result = {
    val calls = new AtomicReference(0)
    withBackend(
      buttonWindow,
      _ => {
        case Event.Click(_, _, _, _, _) =>
          val count = calls.updateAndGet(_ + 1)
          // An `Error` too, because each exception that goes into the shim ends the process.
          if (count === 1) sys.error("the callback fails") else throw new StackOverflowError("test") // scalafix:ok
        case Event.MouseDown(_, _, _, _, _) | Event.MouseUp(_, _, _, _, _) | Event.MouseMove(_, _, _, _) |
             Event.Hover(_, _) | Event.Scroll(_, _, _, _) | Event.KeyDown(_, _, _) | Event.KeyUp(_, _) |
             Event.Focus(_) | Event.Blur(_) | Event.WindowOpened(_) | Event.WindowClosed(_) |
             Event.WindowCloseRequested(_) | Event.WindowNotOpened(_, _) | Event.StartFailed(_) | Event.CloseDelayed |
             Event.ImageFailed(_, _) | Event.TextChanged(_, _, _) | Event.ClipboardRead(_, _) |
             Event.RowsNeeded(_, _, _, _) | Event.CanvasResized(_, _, _) | Event.Dropped(_, _, _, _, _) |
             Event.ActionCalled(_, _) | Event.Dismissed(_) | Event.FilesDropped(_, _, _, _, _) |
             Event.PathsChosen(_, _) | Event.FilesChosen(_, _) =>
          ()
      },
    ) { (_, _) =>
      val clicks = List.fill(2)(clickRoot())
      Result.all(List(clicks ==== List.fill(2)(Right(())), calls.get ==== 2))
    }
  }

  def testWakeException: Result = {
    val calls = new AtomicReference(0)
    withCallbacks(
      buttonWindow,
      _ => ignore,
      () => {
        val _ = calls.updateAndGet(_ + 1)
        sys.error("the wake fails")
      },
    ) { (backend, _) =>
      backend.wake()
      val woken = waitForWakes(1)
      Result.all(List(woken ==== Right(()), Result.assert(calls.get >= 1), clickRoot() ==== Right(())))
    }
  }

  private def waitForWakes(count: Int): Either[BackendError, Unit] = {
    import scala.scalanative.unsigned.*
    HeadlessBackend.result(ShimTestC.waitForWakes(count.toUInt, 10000.toUInt))
  }

  def testPanic: Result = {
    val panicked = HeadlessBackend.result(ShimTestC.panic())
    Result.all(
      List(
        panicked ==== Left(BackendError.Panicked),
        // The process continues: this thread can still use the shim.
        withBackend(buttonWindow, _ => ignore)((_, started) => started ==== Right(())),
      )
    )
  }

  /** With multithreading on, the Scala Native test runner calls a test on a thread of the global `ExecutionContext`.
    * The test app of GPUI does not use AppKit, so it does not need the main thread.
    */
  def testThread: Result = {
    val callbackThread = new AtomicReference(none[Long])
    withBackend(buttonWindow, _ => _ => callbackThread.set(Thread.currentThread().threadId().some)) { (_, started) =>
      Result.all(
        List(
          started ==== Right(()),
          MacOsC.isMainThread() ==== 0,
          callbackThread.get ==== Some(Thread.currentThread().threadId()),
        )
      )
    }
  }

  def testGcInCallback: Result = {
    val correct = new AtomicReference(none[Long])
    withBackend(buttonWindow, _ => _ => correct.set(GcWork.allocateAndCollect().some)) { (_, _) =>
      val clicked = clickRoot()
      Result.all(
        List(
          clicked ==== Right(()),
          correct.get ==== Some(GcWork.TotalBytes),
          // This thread can still allocate and collect after the callback and the return from the shim.
          GcWork.allocateAndCollect() ==== GcWork.TotalBytes,
        )
      )
    }
  }

  /** Without `@blocking`, a collection waits for this thread, and the worker completes 1 or 2 of them at most. */
  private val CollectionsInShim: Long = 5L

  /** An app of a test that runs at the same time can add a wake, so it waits again until the condition is true. */
  @tailrec
  private def waitInShimUntil(done: () => Boolean): Either[BackendError, Unit] =
    if (done()) ().asRight
    else {
      waitForWakes(ShimTestC.wakeCount().toInt + 1) match {
        case Right(()) => waitInShimUntil(done)
        case Left(error) => error.asLeft
      }
    }

  /** This thread waits inside the shim until the worker has completed [[CollectionsInShim]] more collections. So the test
    * does not depend on the speed of the machine. Without `@blocking`, the wait ends with an error after its time limit.
    */
  def testSecondThread: Result = {
    val target = new AtomicLong(Long.MaxValue)
    val worker = GcWorker.start(
      GcWorker.Settings(1.millisecond, 1L),
      count => if (count >= target.get) ShimC.wake() else (),
    )
    withBackend(buttonWindow, _ => ignore) { (_, _) =>
      val before         = worker.collectionCount
      target.set(before + CollectionsInShim)
      val woken          = waitInShimUntil(() => worker.collectionCount >= target.get)
      val after          = worker.collectionCount
      val aliveAfterCall = worker.isAlive
      val _              = worker.stop()
      Result.all(
        List(
          woken ==== Right(()),
          Result
            .assert(after - before >= CollectionsInShim)
            .log(s"The worker completed ${(after - before).show} collections while this thread was inside the shim."),
          Result.assert(aliveAfterCall).log("the worker thread must be alive after the call of the shim"),
          worker.incorrectRuns ==== 0L,
        )
      )
    }
  }

}
