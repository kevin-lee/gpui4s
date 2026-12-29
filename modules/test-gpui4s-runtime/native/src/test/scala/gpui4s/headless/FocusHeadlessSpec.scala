package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** The key events, the focus and the Tab key, from Scala to GPUI and back.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object FocusHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("each key event and each focus event reaches update with its data", testEvents),
    example("a key goes to the element with the focus and to the ones around it", testAround),
    example("Tab uses the tab index, and Enter clicks the element with the focus", testTab),
    example("Cmd.focus of init and of a later update moves the focus and scrolls the list", testCommand),
    example("an element with a key keeps the focus when it moves", testMove),
    example("the focus is gone with its element, and the app continues", testRemove),
    example("a key handler that removes its element gets no more events, and the app continues", testKeyRemoves),
    example("the styles for the focus change the window with no message", testStyles),
  )

  /** The model has the messages, the last one first. */
  private trait TestApp extends AppEntry[Id, List[String], String] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)

    def view(model: List[String]): Element[String]

    /** The handle in the text after `focus `. */
    private def command(msg: String): Cmd[Id, String] =
      Key.from(msg.stripPrefix("focus ")) match {
        case Right(key) if msg.startsWith("focus ") => Cmd.focus(FocusHandle(key))
        case Right(_) | Left(_) => Cmd.none
      }

    def first: Cmd[Id, String] = Cmd.none

    override def window: WindowOptions = WindowOptions("focus", 300.px, 200.px)

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def program: Program[Id, List[String], String] = Program(
      init = (List.empty, first),
      update = (msg, model) => (msg :: model, command(msg)),
      view = view,
      subscriptions = _ => Sub.none,
    )
  }

  private val box: Style = Style.empty.w(100.px).h(40.px)

  private def log(model: List[String]): Element[Nothing] = text(model.reverse.mkString(" "))

  private def handle(name: String): FocusHandle = Key.from(name).fold(_ => FocusHandle.of(0), FocusHandle(_))

  private def shown(app: HeadlessApp): Option[String] = app.drawnTexts.lastOption

  private def pressed(event: KeyDownEvent): String =
    s"${event.keystroke.key.value}/${event.keystroke.char.getOrElse("-")}/" +
      s"${event.keystroke.modifiers.map(_.show).toList.sorted.mkString("+")}/${event.press.show}"

  def testEvents: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] =
        div(
          div(text("first"))
            .withStyle(box)
            .tabIndex(0)
            .onFocus("focus")
            .onBlur("blur")
            .onKeyDownWith(event => pressed(event).some)
            .onKeyUpWith(event => s"up ${event.keystroke.key.value}".some),
          div(text("second")).withStyle(box).tabIndex(0),
          log(model),
        )
    }
    HeadlessApp.run(entry) { app =>
      val actions = List(
        app.key("a"),
        app.key("tab"),
        app.keyDown("shift-a->A", KeyPress.New),
        app.keyDown("한->한", KeyPress.Held),
        app.keyUp("a"),
        app.key("tab"),
        app.key("a"),
      )
      Result.all(
        List(
          actions.sequence_ ==== Right(()),
          // The release of the Tab key goes to the element that has the focus then.
          shown(app) ==== Some("focus up tab a/A/Shift/New 한/한//Held up a blur"),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

  def testAround: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] =
        div(
          div(
            div(text("inner")).withStyle(box).tabIndex(0).onKeyDown(KeyName.Up, "inner"),
            div(text("sibling")).withStyle(box).onKeyDown(KeyName.Up, "sibling"),
          ).onKeyDown(KeyName.Up, "outer"),
          log(model),
        )
    }
    HeadlessApp.run(entry) { app =>
      val actions = List(app.key("up"), app.key("tab"), app.key("up"), app.key("shift-up"), app.key("down"))
      Result.all(
        List(
          actions.sequence_ ==== Right(()),
          shown(app) ==== Some("inner outer"),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testTab: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] =
        div(
          button("last").withStyle(box).tabIndex(1).onClick("last"),
          button("first").withStyle(box).tabIndex(0).onClick("first"),
          button("mouse").withStyle(box).focusable.onClick("mouse"),
          log(model),
        )
    }
    HeadlessApp.run(entry) { app =>
      val steps = List("tab", "enter", "tab", "space", "tab", "shift-tab").map { key =>
        app.key(key).map(_ => app.focusedLabel)
      }
      val click = app.click("mouse").map(_ => app.focusedLabel)
      Result.all(
        List(
          steps ==== List("first", "first", "last", "last", "first", "last").map(label => Right(Some(label))),
          click ==== Right(Some("mouse")),
          shown(app) ==== Some("first last mouse"),
        )
      )
    }
  }

  def testCommand: Result = {
    val entry = new TestApp {
      override def first: Cmd[Id, String] = Cmd.focus(handle("row 1"))

      override def view(model: List[String]): Element[String] = {
        val rows = (1 to 6).toList.map { n =>
          val name = s"row ${n.show}"
          div(text(name))
            .withStyle(box)
            .flexShrink(gpui4s.core.FlexFactor(0f))
            .trackFocus(handle(name))
            .onKeyDownWith { event =>
              event.keystroke.key match {
                case KeyName.End => "focus row 6".some
                case KeyName.Home => "focus row 9".some
                case _ => none
              }
            }
        }
        div(div(rows*).flex.flexCol.w(100.px).h(80.px).overflowYScroll)
      }
    }
    HeadlessApp.run(entry) { app =>
      val first   = app.focusedLabel
      val end     = app.key("end").map(_ => app.focusedLabel)
      val place   = app.bounds("row 6").map(_.y)
      val missing = app.key("home").map(_ => app.focusedLabel)
      Result.all(
        List(
          first ==== Some("row 1"),
          end ==== Right(Some("row 6")),
          place ==== Some(40f),
          missing ==== Right(Some("row 6")),
          entry.errors.get ==== List(RuntimeError.FocusTargetNotFound(handle("row 9"))),
          app.treesAgree ==== true,
        )
      )
    }
  }

  def testMove: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] = {
        val names = if (model.contains("move")) List("c", "b", "a") else List("a", "b", "c")
        div(
          div(names.map(name => row(name).key(handle(name).key))*),
          log(model),
        )
      }

      private def row(name: String): Element[String] =
        div(text(name)).withStyle(box).tabIndex(0).onKeyDown(KeyName.Up, "move").onBlur("blur")
    }
    HeadlessApp.run(entry) { app =>
      val before = app.key("tab").map(_ => app.focusedLabel)
      val place  = app.bounds("a").map(_.y)
      val after  = app.key("up").map(_ => app.focusedLabel)
      Result.all(
        List(
          before ==== Right(Some("a")),
          place ==== Some(0f),
          after ==== Right(Some("a")),
          app.bounds("a").map(_.y) ==== Some(80f),
          shown(app) ==== Some("move"),
        )
      )
    }
  }

  def testRemove: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] = {
        val names = if (model.contains("remove")) List("a", "c") else List("a", "b", "c")
        div(
          div(names.map { name =>
            div(text(name)).withStyle(box).tabIndex(0).onBlur(s"blur-$name").key(handle(name).key)
          }*),
          button("remove").onClick("remove"),
          log(model),
        )
      }
    }
    HeadlessApp.run(entry) { app =>
      val before = List(app.key("tab"), app.key("tab")).sequence_.map(_ => app.focusedLabel)
      val gone   = app.click("remove").map(_ => app.focusedLabel)
      val next   = app.key("tab").map(_ => app.focusedLabel)
      Result.all(
        List(
          before ==== Right(Some("b")),
          gone ==== Right(None),
          next ==== Right(Some("a")),
          shown(app) ==== Some("blur-a remove"),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  /** The key goes to the inner element, which removes both, and then to the outer one. */
  def testKeyRemoves: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] = {
        val rows =
          if (model.contains("inner")) List.empty
          else
            List(
              div(div(text("inner")).withStyle(box).tabIndex(0).onKeyDown(KeyName.Delete, "inner"))
                .onKeyDown(KeyName.Delete, "outer")
                .key(1)
            )
        div(rows ::: List(button("next").tabIndex(0).onClick("click").key(2), log(model).key(3))*)
      }
    }
    HeadlessApp.run(entry) { app =>
      val actions = List(app.key("tab"), app.key("delete"), app.key("tab"), app.key("enter"))
      Result.all(
        List(
          actions.sequence_ ==== Right(()),
          app.nodeOf("inner") ==== None,
          shown(app) ==== Some("inner click"),
          // GPUI calls the listener of the outer element too.
          entry.errors.get.collect { case RuntimeError.HandlerNotFound(_) => 1 } ==== List(1),
          entry.errors.get.length ==== 1,
        )
      )
    }
  }

  def testStyles: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] =
        div(
          div(text("box"))
            .withStyle(box)
            .tabIndex(0)
            .focus(Style.empty.w(150.px))
            .focusVisible(Style.empty.w(200.px)),
          div(div(text("inside")).withStyle(box).focusable.inFocus(Style.empty.w(50.px))).tabIndex(0),
        )
    }
    HeadlessApp.run(entry) { app =>
      def widths: List[Option[Float]] = List("box", "inside").map(app.bounds(_).map(_.width))
      val before                      = widths
      val key                         = app.key("tab").map(_ => widths)
      val next                        = app.key("tab").map(_ => widths)
      val mouse                       = app.press("box").flatMap(_ => app.release("box")).map(_ => widths)
      Result.all(
        List(
          before ==== List(Some(100f), Some(100f)),
          key ==== Right(List(Some(200f), Some(100f))),
          next ==== Right(List(Some(100f), Some(50f))),
          mouse ==== Right(List(Some(150f), Some(100f))),
        )
      )
    }
  }

}
