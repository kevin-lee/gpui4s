package gpui4s.testkit

import cats.Id
import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import gpui4s.ui.AppEntry
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** The extra windows of an app with the reference backend: when they open and close, what they show, and what happens
  * when one cannot open.
  *
  * @author Kevin Lee
  * @since 2027-01-01
  */
object WindowSpec extends Properties {

  override def tests: List[Test] = List(
    property("the open windows and their content are the ones of the model, and no node stays", testRandom),
    example("an extra window opens with its options, also at the start, and shows each change of the model", testShow),
    example("a window keeps its ID while its key stays, and only its title and its content change", testChange),
    example("a window that opens again is a new window", testAgain),
    example("the close button sends the message, and the window stays open until the model drops it", testClose),
    example("a window that does not open gives 1 error and its message, and the app continues", testNotOpened),
    example("a window that does not open does not open again while the app keeps its key", testNoRetry),
    example("a browser reports the first extra window, and each one gives its message", testBrowser),
    example("the app ends with the main window, and closes the others", testMainCloses),
    example("an app with 1 window sends nothing at its end", testOneWindow),
    example(
      "an event for a window that is closed changes nothing, and one for an unknown window is an error",
      testLate
    ),
    example("a click, a text field and a virtual list work in an extra window", testContent),
    example("windows that throws is reported, the earlier windows stay, and the main one changes", testThrows),
    example("a text in an extra window waits for its answer while windows throws", testTypedWhileThrows),
    example("only the first window with a key opens, and the duplicate is reported one time", testDuplicate),
    example("2 windows share an image, and it goes away with the last one", testImage),
    example("a command brings a window to the front, and an unknown key is an error", testFront),
    example("a focus handle is searched in the main window first, and then in the others", testFocus),
  )

  final private case class Model(open: List[Int], text: String, isBroken: Boolean) derives Eq, Show

  private enum Msg {
    case Open(id: Int)
    case OpenInFront(id: Int)
    case Close(id: Int)
    case Type(text: String)
    case Break(isBroken: Boolean)
    case Run(cmd: Cmd[Id, Msg])
    case Ignore
  }

  private val main: WindowId = WindowId(1L)

  /** Each test sends its messages with this list, because a message needs an event of the backend. */
  final private class App(
    val backend: ReferenceBackend,
    first: Model,
    windowsOf: Model => List[AppWindow[Msg]],
  ) extends AppEntry[Id, Model, Msg] {
    private val next: AtomicReference[Msg]             = new AtomicReference(Msg.Ignore)
    val allErrors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)
    val allMessages: AtomicReference[List[Msg]]        = new AtomicReference(List.empty)

    override def window: WindowOptions = WindowOptions.titled("main")

    override def windows(model: Model): List[AppWindow[Msg]] =
      if (model.isBroken) sys.error("windows") else windowsOf(model)

    override def onError(error: RuntimeError): Unit = {
      val _ = allErrors.updateAndGet(error :: _)
    }

    override def program: Program[Id, Model, Msg] =
      Program((first, Cmd.none), update, model => mainView(model).onClickWith(_ => next.get.some), _ => Sub.none)

    private def update(msg: Msg, model: Model): (Model, Cmd[Id, Msg]) = {
      val _ = allMessages.updateAndGet(msg :: _)
      msg match {
        case Msg.Open(id) => (model.copy(open = model.open ::: List(id)), Cmd.none)
        case Msg.OpenInFront(id) => (model.copy(open = model.open ::: List(id)), Cmd.bringToFront(id))
        case Msg.Close(id) => (model.copy(open = model.open.filterNot(_ === id)), Cmd.none)
        case Msg.Type(text) => (model.copy(text = text), Cmd.none)
        case Msg.Break(isBroken) => (model.copy(isBroken = isBroken), Cmd.none)
        case Msg.Run(cmd) => (model, cmd)
        case Msg.Ignore => (model, Cmd.none)
      }
    }

    def start(): App = {
      val _ = runWith(backend)
      backend.send(List(Event.WindowOpened(main)))
      this
    }

    def send(msgs: Msg*): Unit = msgs.foreach { msg =>
      next.set(msg)
      backend.tree.windows.get(main).foreach(window => click(window.root))
    }

    def errors: List[RuntimeError] = allErrors.get.reverse

    /** The messages that did not come from [[send]]. */
    def closes: Int = allMessages.get.count {
      case Msg.Close(_) => true
      case Msg.Open(_) | Msg.OpenInFront(_) | Msg.Type(_) | Msg.Break(_) | Msg.Run(_) | Msg.Ignore => false
    }

    def click(node: NodeId): Unit = backend.send(
      List(Event.Click(node, ClickSource.Mouse, Position(1.px, 1.px), Set.empty, ClickCount(1)))
    )

    def titles: List[String] = backend.windows.map { case (_, window) => window.options.title }

    def extraIds: List[WindowId] = backend.windows.map { case (id, _) => id }.filter(_ =!= main)

    def texts(window: WindowId): List[String] = backend.shape(window).toList.flatMap(_.nodes).collect {
      case TreeShape.Node(_, TreeShape.Content.Text(content), _, _) => content
    }
  }

  private def mainView(model: Model): Element.Div[Msg] = div(text(model.text))

  private def noteView(model: Model, id: Int): Element[Msg] = div(text(s"${id.show}: ${model.text}"))

  private def options(id: Int): WindowOptions = WindowOptions(s"note ${id.show}", 200.px, 100.px)

  private def notes(model: Model): List[AppWindow[Msg]] =
    model.open.map(id => AppWindow(id, options(id), Msg.Close(id))(noteView(model, id)))

  private def start(open: Int*)(windowsOf: Model => List[AppWindow[Msg]]): App =
    new App(ReferenceBackend.create(), Model(open.toList, "a", isBroken = false), windowsOf).start()

  def testRandom: Property =
    for {
      lists <- Gen.int(Range.linear(1, 5)).list(Range.linear(0, 5)).list(Range.linear(1, 10)).log("lists")
    } yield {
      val app     = start()(notes)
      val results = lists.zipWithIndex.map {
        case (ids, index) =>
          val open    = ids.distinct
          val content = s"text ${index.show}"
          app.send(app.titles.drop(1).flatMap(_.drop(5).toIntOption).map(Msg.Close(_))*)
          app.send(open.map(Msg.Open(_))*)
          app.send(Msg.Type(content))
          val model   = Model(open, content, isBroken = false)
          Result.all(
            List(
              app.titles ==== "main" :: open.map(id => options(id).title),
              app.extraIds.map(app.texts) ==== open.map(id => List(s"${id.show}: ${model.text}")),
              app.texts(main) ==== List(content),
              app.backend.unusedNodes ==== Set.empty,
            )
          )
      }
      Result.all((app.errors ==== List.empty) :: results)
    }

  def testShow: Result = {
    val small  = options(1).minSize(50.px, 40.px)
    val app    =
      start(1)(model => model.open.map(id => AppWindow(id, small, Msg.Close(id))(noteView(model, id))))
    val first  = app.backend.windows.map { case (id, window) => (id, window.role, window.options) }
    val before = app.extraIds.map(app.texts)
    app.send(Msg.Type("b"))
    Result.all(
      List(
        first ==== List(
          (main, WindowRole.Main, WindowOptions.titled("main")),
          (WindowId(2L), WindowRole.Extra, small),
        ),
        before ==== List(List("1: a")),
        (app.texts(main), app.extraIds.map(app.texts)) ==== ((List("b"), List(List("1: b")))),
        app.errors ==== List.empty,
      )
    )
  }

  def testChange: Result = {
    val app     = start(1, 2)(model =>
      model.open.map(id => AppWindow(id, options(id).copy(title = model.text), Msg.Close(id))(noteView(model, id)))
    )
    val ids     = app.extraIds
    app.send(Msg.Type("b"))
    val changed = (app.extraIds, app.titles)
    val batches = app.backend.batches
    app.send(Msg.Type("b"))
    Result.all(
      List(
        changed ==== ((ids, List("main", "b", "b"))),
        app.backend.batches ==== batches,
      )
    )
  }

  def testAgain: Result = {
    val app  = start(1)(notes)
    val ids  = app.extraIds
    app.send(Msg.Close(1), Msg.Open(1))
    val next = app.extraIds
    Result.all(List((ids, next) ==== ((List(WindowId(2L)), List(WindowId(3L)))), app.errors ==== List.empty))
  }

  def testClose: Result = {
    val app    = start(1, 2)(notes)
    app.backend.clickCloseOf(WindowId(2L))
    val closed = (app.titles, app.closes)
    val stays  =
      start(1)(model => model.open.map(id => AppWindow(id, options(id), Msg.Type("sure?"))(noteView(model, id))))
    stays.backend.clickCloseOf(WindowId(2L))
    Result.all(
      List(
        closed ==== ((List("main", "note 2"), 1)),
        stays.titles ==== List("main", "note 1"),
        stays.texts(WindowId(2L)) ==== List("1: sure?"),
        app.errors ::: stays.errors ==== List.empty,
      )
    )
  }

  def testNotOpened: Result = {
    val app    = start(1, 2)(notes)
    app.backend.send(List(Event.WindowNotOpened(WindowId(2L), "no display")))
    val failed = (app.titles, app.closes, app.errors)
    app.send(Msg.Open(1), Msg.Type("b"))
    Result.all(
      List(
        failed ==== ((List("main", "note 2"), 1, List(RuntimeError.WindowNotOpened(Key.Number(1L), "no display")))),
        app.titles ==== List("main", "note 2", "note 1"),
        app.texts(WindowId(4L)) ==== List("1: b"),
        app.backend.unusedNodes ==== Set.empty,
      )
    )
  }

  def testNoRetry: Result = {
    // The app ignores the message, so its model keeps the window.
    val app    = start(1)(model => model.open.map(id => AppWindow(id, options(id), Msg.Ignore)(noteView(model, id))))
    app.backend.send(List(Event.WindowNotOpened(WindowId(2L), "no display")))
    app.send(Msg.Type("b"), Msg.Type("c"))
    // A window that closed with no request follows the same rule.
    app.backend.send(List(Event.WindowClosed(WindowId(2L))))
    val during = (app.titles, app.texts(main))
    app.send(Msg.Close(1), Msg.Open(1))
    Result.all(
      List(
        during ==== ((List("main"), List("c"))),
        app.titles ==== List("main", "note 1"),
        app.errors.length ==== 1,
      )
    )
  }

  def testBrowser: Result = {
    val app     = new App(ReferenceBackend.browser(), Model(List(1), "a", isBroken = false), notes).start()
    val first   = (app.titles, app.closes)
    app.send(Msg.Open(2))
    app.send(Msg.Run(Cmd.bringToFront(2)))
    // Both commands come in one pass, before the app knows that the window cannot open.
    app.send(Msg.OpenInFront(3), Msg.Type("b"))
    val stays   = new App(
      ReferenceBackend.browser(),
      Model(List(1), "a", isBroken = false),
      model =>
        model.open.map { id =>
          AppWindow(id, options(id).copy(title = model.text), Msg.Ignore)(noteView(model, id))
        },
    ).start()
    stays.send(Msg.Type("b"), Msg.Run(Cmd.bringToFront(1)), Msg.Close(1))
    val missing = RuntimeError.NotSupported(PlatformFeature.MoreWindows)
    Result.all(
      List(
        first ==== ((List("main"), 1)),
        (app.titles, app.closes, app.texts(main)) ==== ((List("main"), 3, List("b"))),
        app.errors ==== List(missing, RuntimeError.WindowNotFound(Key.Number(2L))),
        app.backend.unusedNodes ==== Set.empty,
        (stays.titles, stays.texts(main), stays.errors) ==== ((List("main"), List("b"), List(missing))),
        stays.backend.unusedNodes ==== Set.empty,
      )
    )
  }

  def testMainCloses: Result = {
    val app     = start(1)(notes)
    app.backend.clickClose()
    val ended   = app.backend.tree.app
    val batches = app.backend.batches
    app.backend.send(List(Event.WindowClosed(WindowId(2L))))
    val failed  = start(1)(notes)
    failed.backend.send(List(Event.StartFailed(StartFailure.WindowNotOpened(main, "no display"))))
    Result.all(
      List(
        ended ==== AppState.Quit,
        app.backend.batches ==== batches,
        (app.closes, app.errors) ==== ((0, List.empty)),
        failed.backend.tree.app ==== AppState.Quit,
      )
    )
  }

  def testOneWindow: Result = {
    val app     = start()(notes)
    val batches = app.backend.batches
    app.backend.clickClose()
    Result.all(List(app.backend.batches ==== batches, app.backend.tree.app ==== AppState.Open))
  }

  def testLate: Result = {
    val app     = start(1)(notes)
    app.send(Msg.Close(1))
    val batches = app.backend.batches
    val late    = WindowId(2L)
    app
      .backend
      .send(
        List(
          Event.WindowOpened(late),
          Event.WindowCloseRequested(late),
          Event.WindowNotOpened(late, "no display"),
          Event.WindowClosed(late),
        )
      )
    val after   = (app.errors, app.closes, app.backend.batches)
    val unknown = WindowId(9L)
    app.backend.send(List(Event.WindowCloseRequested(unknown), Event.WindowNotOpened(unknown, "a")))
    Result.all(
      List(
        after ==== ((List.empty, 1, batches)),
        app.errors ==== List.fill(2)(RuntimeError.UnknownWindow(unknown)),
      )
    )
  }

  def testContent: Result = {
    val app     = start(1)(model =>
      model.open.map { id =>
        AppWindow(id, options(id), Msg.Close(id))(
          div(
            // The model does not accept the text "x".
            textField(model.text).onTextChanged(text => if (text === "x") Msg.Ignore else Msg.Type(text)),
            button("b").onClick(Msg.Type("clicked")),
            virtualList(Vector.tabulate(100)(identity), 10.px)(identity)(row => text(s"row ${row.show}")).h(50.px),
          )
        )
      }
    )
    val nodes   = app.backend.tree.nodes
    val fields  = nodes.collect { case (id, ReferenceNode.TextField(_, _, _, _, _)) => id }.toList
    val buttons = nodes
      .collect {
        case (id, ReferenceNode.Div(_, events, _, _)) if events.contains(EventKind.Click) => id
      }
      .toList
      .filterNot(id => app.backend.tree.windows.values.exists(_.root === id))
    fields.foreach(app.backend.typeText(_, "x"))
    val refused = fields.flatMap(app.backend.fieldText)
    fields.foreach(app.backend.typeText(_, "typed"))
    val typed   = app.texts(main)
    buttons.foreach(app.click)
    app.backend.lists.foreach(app.backend.needRows(_, 3, 2, List.empty))
    Result.all(
      List(
        refused ==== List("a"),
        typed ==== List("typed"),
        app.texts(main) ==== List("clicked"),
        fields.flatMap(app.backend.fieldText) ==== List("clicked"),
        app.texts(WindowId(2L)).filter(_.startsWith("row")) ==== List("row 3", "row 4"),
        app.titles ==== List("main", "note 1"),
        app.errors ==== List.empty,
      )
    )
  }

  private def functions(errors: List[RuntimeError]): List[AppFunction] =
    errors.collect { case RuntimeError.AppFailed(function, _) => function }

  def testThrows: Result = {
    val app    = start(1)(notes)
    app.send(Msg.Break(true), Msg.Type("b"), Msg.Open(2))
    val broken = (app.titles, app.texts(main), app.texts(WindowId(2L)), functions(app.errors).distinct)
    app.send(Msg.Break(false))
    Result.all(
      List(
        broken ==== ((List("main", "note 1"), List("b"), List("1: a"), List(AppFunction.Windows))),
        app.titles ==== List("main", "note 1", "note 2"),
        app.texts(WindowId(2L)) ==== List("1: b"),
        app.backend.unusedNodes ==== Set.empty,
      )
    )
  }

  def testTypedWhileThrows: Result = {
    // No handler takes the text, so the field must show the text of the model again.
    val app    =
      start(1)(model => model.open.map(id => AppWindow(id, options(id), Msg.Close(id))(div(textField("model")))))
    val field  = app.backend.tree.nodes.collect { case (id, ReferenceNode.TextField(_, _, _, _, _)) => id }.toList
    app.send(Msg.Break(true))
    field.foreach(app.backend.typeText(_, "typed"))
    val during = field.flatMap(app.backend.fieldText)
    app.send(Msg.Break(false))
    Result.all(List(during ==== List("typed"), field.flatMap(app.backend.fieldText) ==== List("model")))
  }

  def testDuplicate: Result = {
    val app   = start(1, 1, 2)(notes)
    app.send(Msg.Type("b"))
    val first = (app.titles, app.errors)
    app.send(Msg.Close(1), Msg.Open(1), Msg.Open(1))
    Result.all(
      List(
        first ==== ((List("main", "note 1", "note 2"), List(RuntimeError.DuplicateWindow(Key.Number(1L))))),
        app.errors.length ==== 2,
        app.titles ==== List("main", "note 2", "note 1"),
      )
    )
  }

  def testImage: Result = {
    val source = ImageSource.uri("https://example.com/a.png")
    val app    = start(1, 2)(model =>
      model.open.map(id => AppWindow(id, options(id), Msg.Close(id))(div(img(source).size(10.px))))
    )
    val both   = app.backend.tree.images.values.toList
    app.send(Msg.Close(1))
    val one    = app.backend.tree.images.values.toList
    app.send(Msg.Close(2))
    Result.all(List(both ==== List(source), one ==== List(source), app.backend.tree.images.size ==== 0))
  }

  def testFront: Result = {
    val app = start(1)(notes)
    app.send(
      Msg.Run(Cmd.bringToFront(1)),
      Msg.Run(Cmd.bringMainToFront),
      Msg.Run(Cmd.bringToFront(7)),
      Msg.OpenInFront(2)
    )
    Result.all(
      List(
        app.backend.broughtToFront ==== List(WindowId(2L), main, WindowId(3L)),
        app.errors ==== List(RuntimeError.WindowNotFound(Key.Number(7L))),
      )
    )
  }

  def testFocus: Result = {
    val handle = FocusHandle.of(1)
    val other  = FocusHandle.of(2)
    val app    = start(1, 2)(model =>
      model.open.map { id =>
        AppWindow(id, options(id), Msg.Close(id))(
          div(div.trackFocus(handle)(text(id.show)), div.trackFocus(FocusHandle.of(id + 1))(text("other")))
        )
      }
    )
    app.send(Msg.Run(Cmd.focus(handle)), Msg.Run(Cmd.focus(other)), Msg.Run(Cmd.focus(FocusHandle.of(3))))
    // The windows of the 3 nodes.
    val roots  = app.backend.focused.flatMap(node => app.backend.tree.parents.get(node))
    val ids    = roots.flatMap(root => app.backend.windows.collect { case (id, window) if window.root === root => id })
    Result.all(List(ids ==== List(2L, 2L, 3L).map(WindowId(_)), app.errors ==== List.empty))
  }

}
