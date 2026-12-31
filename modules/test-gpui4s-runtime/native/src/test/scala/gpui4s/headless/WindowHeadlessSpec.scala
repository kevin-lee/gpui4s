package gpui4s.headless

import cats.syntax.all.*
import gpui4s.core.ImageSource
import gpui4s.protocol.WindowId
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{Future, Promise}

/** An app with more windows, end to end with the Rust shim, in GPUI test windows that need no display.
  *
  * @author Kevin Lee
  * @since 2027-01-01
  */
object WindowHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("2 windows show the same change, and only a changed window draws", testChange),
    example("each window closes alone, also from inside its own click", testClose),
    example("the main window closes the others and ends the app", testMain),
    example("the focus, the IME, a shortcut and a popup of one window do not change the other one", testAlone),
    example("2 windows show an image, and its pixels go away with the last one", testImage),
    example("a command brings a window to the front", testFront),
    example("marked work asks in the main window, and does not stop the close of an extra one", testWork),
  )

  /** @param open  the extra windows
    * @param popup the window with an open popup
    */
  final private case class Model(open: List[Int], count: Int, own: Int, popup: Option[Int], names: Map[Int, String])

  private enum Msg {
    case Open(id: Int)
    case Close(id: Int)
    case Add
    case AddOwn
    case Popup(id: Option[Int])
    case Name(id: Int, text: String)
    case Front(id: Int)
    case Work
  }

  private val AddAction: Action = Action("add")

  private val picture: ImageSource = ImageSource.bytes(
    ImageFormat.Svg,
    ImageBytes(
      """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10"/></svg>"""
        .getBytes(StandardCharsets.UTF_8)
    ),
  )

  final private class App extends AppEntry[Future, Model, Msg] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)
    private val work: Promise[Msg]                  = Promise()

    override def window: WindowOptions = WindowOptions("main", 300.px, 300.px)

    override def windows(model: Model): List[AppWindow[Msg]] = model.open.map { id =>
      AppWindow(id, WindowOptions(s"window ${id.show}", 300.px, 300.px), Msg.Close(id))(
        content(model, id, s"own ${model.own.show}")
      )
    }

    override def keyBindings(model: Model): List[KeyBinding] =
      List(KeyBinding(Shortcut.secondary(KeyName("k")), AddAction))

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def program: Program[Future, Model, Msg] =
      Program((Model(List.empty, 0, 0, none, Map.empty), Cmd.none), update, content(_, 0, "main"), _ => Sub.none)

    private def update(msg: Msg, model: Model): (Model, Cmd[Future, Msg]) = msg match {
      case Msg.Open(id) => (model.copy(open = model.open ::: List(id)), Cmd.none)
      case Msg.Close(id) => (model.copy(open = model.open.filterNot(_ === id)), Cmd.none)
      case Msg.Add => (model.copy(count = model.count + 1), Cmd.none)
      case Msg.AddOwn => (model.copy(own = model.own + 1), Cmd.none)
      case Msg.Popup(id) => (model.copy(popup = id), Cmd.none)
      case Msg.Name(id, text) => (model.copy(names = model.names.updated(id, text)), Cmd.none)
      case Msg.Front(id) => (model, if (id === 0) Cmd.bringMainToFront else Cmd.bringToFront(id))
      case Msg.Work => (model, Cmd.effect(work.future).askBeforeClose)
    }

    /** The window 0 is the main one. */
    private def content(model: Model, id: Int, title: String): Element[Msg] = {
      val more = button("popup").onClick(Msg.Popup(id.some)).tabIndex(0)
      div
        .onAction(AddAction, Msg.Add)(
          text(title),
          text(s"count ${model.count.show}"),
          button("open 1").onClick(Msg.Open(1)),
          button("open 2").onClick(Msg.Open(2)),
          button("close").onClick(Msg.Close(id)),
          button("add").onClick(Msg.Add),
          button("add own").onClick(Msg.AddOwn),
          button("front 0").onClick(Msg.Front(0)),
          button("front 1").onClick(Msg.Front(1)),
          button("work").onClick(Msg.Work),
          if (model.popup.contains(id)) more(popup(Placement.below).onDismiss(Msg.Popup(none))(text("inside")))
          else more,
          textField(model.names.getOrElse(id, ""))
            .placeholder(s"name ${id.show}")
            .tabIndex(0)
            .onTextChanged(Msg.Name(id, _)),
          if (id === 0) text("no picture") else img(picture).size(10.px),
        )
    }
  }

  private val main: WindowId = WindowId(1L)
  private val one: WindowId  = WindowId(2L)
  private val two: WindowId  = WindowId(3L)

  private def run(test: (HeadlessApp, App) => Result): Result = {
    val entry = new App
    HeadlessApp.run(entry) { app =>
      val opened = app.click("open 1").flatMap(_ => app.click("open 2"))
      val result = test(app, entry)
      Result.all(
        List(
          opened ==== Right(()),
          result,
          entry.errors.get ==== List.empty,
          Result.assert(app.treesAgree).log("the trees differ"),
        )
      )
    }
  }

  private def in[A](app: HeadlessApp, window: WindowId)(act: => A): A = {
    val _ = app.select(window)
    act
  }

  private def counts(app: HeadlessApp): List[Option[String]] =
    List(main, one, two).map(window => in(app, window)(app.drawnTexts.find(_.startsWith("count"))))

  def testChange: Result = run { (app, _) =>
    val clicked = in(app, one)(app.click("add"))
    val shown   = counts(app)
    val _       = app.select(two)
    val before  = List(main, one, two).map(app.frames)
    val own     = app.click("add own")
    val after   = List(main, one, two).map(app.frames)
    Result.all(
      List(
        List(clicked, own).sequence_ ==== Right(()),
        shown ==== List.fill(3)(Some("count 1")),
        app.windowCount ==== 3,
        before.zip(after).map { case (before, after) => after > before } ==== List(false, true, true),
      )
    )
  }

  def testClose: Result = run { (app, _) =>
    val button  = in(app, one)(app.closeWindow())
    val left    = app.windowCount
    val clicked = in(app, two)(app.click("close"))
    val added   = in(app, main)(app.click("add"))
    val again   = app.click("open 1")
    Result.all(
      List(
        Result.assert(button.isLeft),
        List(clicked, added, again).sequence_ ==== Right(()),
        (left, app.windowCount, app.hasEnded) ==== ((2, 2, false)),
        in(app, WindowId(4L))(app.drawnTexts.find(_.startsWith("count"))) ==== Some("count 1"),
      )
    )
  }

  def testMain: Result = run { (app, _) =>
    val closed = in(app, main)(app.closeWindow())
    Result.all(List(closed ==== Right(()), app.windowCount ==== 0, app.hasEnded ==== true))
  }

  def testAlone: Result = run { (app, _) =>
    val first   = in(app, one)(app.key("shift-tab").flatMap(_ => app.compose("하")))
    val second  = in(app, two)(app.key("tab").flatMap(_ => app.key("enter")))
    val popups  = List(main, one, two).map(window => in(app, window)(app.drawnTexts.contains("inside")))
    val field   = app.field("name 1")
    val focused = List(one, two).map(window => in(app, window)(app.focused.isDefined))
    // Escape in another window.
    val escape  = in(app, main)(app.key("escape"))
    val open    = in(app, two)(app.drawnTexts.contains("inside"))
    val key     = app.key("cmd-k")
    val done    = in(app, one)(app.commit("한").flatMap(_ => app.key("cmd-k")))
    Result.all(
      List(
        List(first, second, escape, key, done).sequence_ ==== Right(()),
        popups ==== List(false, false, true),
        open ==== true,
        focused ==== List(true, true),
        field.map(_.marked) ==== Some("하"),
        app.field("name 1").map(_.text) ==== Some("한"),
        app.field("name 2").map(_.text) ==== Some(""),
        counts(app) ==== List.fill(3)(Some("count 2")),
      )
    )
  }

  def testImage: Result = run { (app, _) =>
    def inMemory: List[Boolean] = app.images.keys.toList.map(app.hasInMemory)
    val both                    = inMemory
    val image                   = app.images.keys.toList
    val first                   = in(app, one)(app.click("close"))
    val left                    = inMemory
    val second                  = in(app, two)(app.click("close"))
    Result.all(
      List(
        List(first, second).sequence_ ==== Right(()),
        (both, left) ==== ((List(true), List(true))),
        image.map(app.hasInMemory) ==== List(false),
        app.images.size ==== 0,
      )
    )
  }

  def testFront: Result = run { (app, _) =>
    val front  = in(app, two)(app.click("front 1"))
    val active = app.activeWindow
    val back   = app.click("front 0")
    Result.all(List(List(front, back).sequence_ ==== Right(()), (active, app.activeWindow) ==== ((one, main))))
  }

  def testWork: Result = run { (app, _) =>
    val started = in(app, one)(app.click("work"))
    val extra   = app.closeWindow()
    val silent  = app.question
    val left    = app.windowCount
    val refused = in(app, main)(app.closeWindow())
    val asked   = app.question
    val answer  = app.answer("Quit Now")
    Result.all(
      List(
        List(started, answer).sequence_ ==== Right(()),
        Result.assert(extra.isLeft && refused.isLeft),
        (silent, left) ==== ((None, 2)),
        Result.assert(asked.isDefined),
        (app.windowCount, app.hasEnded) ==== ((0, true)),
      )
    )
  }

}
