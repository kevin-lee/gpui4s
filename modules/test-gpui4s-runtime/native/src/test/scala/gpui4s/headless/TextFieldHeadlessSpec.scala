package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec

/** The text field and the clipboard, from Scala to GPUI and back.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object TextFieldHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("each typed character shows and reaches update, and the keys move the cursor and select", testTyping),
    example("unfinished Korean text shows, and update gets each step of it", testIme),
    example("a text that update changes shows, also after unfinished text", testCorrection),
    example("fast typing loses no character while update and view are slow", testSlow),
    example("the field keeps its cursor and its selection when other elements come, go and move", testSiblings),
    example("copy, cut, paste and undo work with the keyboard", testClipboardKeys),
    example("Cmd.writeClipboard and Cmd.readClipboard use the clipboard of the platform", testCommands),
    example("the app empties the field after Enter, and undo does not bring the text back", testEnter),
    property("the window shows the text of the model after random acts, and the trees agree", testRandom),
  )

  final private case class Model(text: String, seen: List[String], log: List[String])

  private enum Msg {
    case Typed(text: String)
    case Enter
    case Copy
    case Read
    case Got(line: String)
  }

  private trait TestApp extends AppEntry[Id, Model, Msg] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)

    val last: AtomicReference[Model] = new AtomicReference(Model("", List.empty, List.empty))

    /** What `update` keeps of a typed text. */
    def accept(typed: String): String = typed

    def content(model: Model): Element[Msg] = div(field(model))

    protected def field(model: Model): Element[Msg] =
      textField(model.text)
        .placeholder("Name")
        .w(200.px)
        .onTextChanged(Msg.Typed(_))
        .onKeyDown(KeyName.Enter, Msg.Enter)

    override def window: WindowOptions = WindowOptions("text field", 300.px, 200.px)

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def program: Program[Id, Model, Msg] = Program(
      init = (last.get, Cmd.none),
      update = (msg, model) => {
        val (next, cmd) = update(msg, model)
        last.set(next)
        (next, cmd)
      },
      view = content,
      subscriptions = _ => Sub.none,
    )

    private def update(msg: Msg, model: Model): (Model, Cmd[Id, Msg]) = msg match {
      case Msg.Typed(text) => (model.copy(text = accept(text), seen = text :: model.seen), Cmd.none)
      case Msg.Enter => (model.copy(text = "", log = model.text :: model.log), Cmd.none)
      case Msg.Copy => (model, Cmd.writeClipboard(model.text))
      case Msg.Read =>
        (
          model,
          Cmd.readClipboard {
            case Right(text) => Msg.Got(text.getOrElse("nothing"))
            case Left(ClipboardError.Unavailable) => Msg.Got("unavailable")
            case Left(ClipboardError.Denied(reason)) => Msg.Got(reason)
          },
        )
      case Msg.Got(line) => (model.copy(log = line :: model.log), Cmd.none)
    }
  }

  private def shown(text: String, anchor: Int, head: Int): Option[HeadlessApp.Field] =
    HeadlessApp.Field(text, anchor, head, "").some

  def testTyping: Result = {
    val entry = new TestApp {}
    HeadlessApp.run(entry) { app =>
      val typed    = app.key("tab").flatMap(_ => app.typeText("a 한b"))
      val afterAll = app.field("Name")
      val moved    = List("left", "shift-left", "shift-left").traverse_(app.key(_))
      val selected = app.field("Name")
      val replaced = app.typeText("X")
      Result.all(
        List(
          List(typed, moved, replaced).sequence_ ==== Right(()),
          afterAll ==== shown("a 한b", 4, 4),
          selected ==== shown("a 한b", 3, 1),
          app.field("Name") ==== shown("aXb", 2, 2),
          entry.last.get.seen.reverse ==== List("a", "a ", "a 한", "a 한b", "aXb"),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

  def testIme: Result = {
    val entry = new TestApp {}
    HeadlessApp.run(entry) { app =>
      val typed      = app.key("tab").flatMap(_ => app.typeText("a"))
      val steps      = List("ㅎ", "하", "한").map(text => app.compose(text).map(_ => app.field("Name")))
      val enter      = app.key("enter")
      val unfinished = entry.last.get
      val done       = app.commit("한")
      val finished   = app.field("Name")
      val next       = app.key("enter")
      Result.all(
        List(
          List(typed, enter, done, next).sequence_ ==== Right(()),
          steps ==== List("ㅎ", "하", "한").map(text => Right(HeadlessApp.Field(s"a$text", 2, 2, text).some)),
          unfinished.seen.reverse ==== List("a", "aㅎ", "a하", "a한"),
          // The IME used the first Enter.
          unfinished.log ==== List.empty,
          finished ==== shown("a한", 2, 2),
          entry.last.get.log ==== List("a한"),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testCorrection: Result = {
    val entry = new TestApp {
      override def accept(typed: String): String = typed.map(_.toUpper).filterNot(_ === '한')
    }
    HeadlessApp.run(entry) { app =>
      val typed    = app.key("tab").flatMap(_ => app.typeText("ab"))
      val upper    = app.field("Name")
      val compose  = app.compose("한")
      val waits    = app.field("Name").map(_.text)
      val commit   = app.commit("한")
      val finished = app.field("Name").map(_.text)
      Result.all(
        List(
          List(typed, compose, commit).sequence_ ==== Right(()),
          upper ==== shown("AB", 2, 2),
          // Another text would stop the IME.
          waits ==== Some("AB한"),
          finished ==== Some("AB"),
          entry.last.get.text ==== "AB",
          app.treesAgree ==== true,
        )
      )
    }
  }

  /** Keeps the thread busy for 5 milliseconds. */
  private def work(): Unit = {
    val end        = System.nanoTime() + 5000000L
    @tailrec
    def go(): Unit = if (System.nanoTime() < end) go() else ()
    go()
  }

  def testSlow: Result = {
    val entry = new TestApp {
      override def accept(typed: String): String = {
        work()
        typed.map(_.toUpper)
      }

      override def content(model: Model): Element[Msg] = {
        work()
        div(field(model))
      }
    }
    val text  = "the quick brown fox jumps over 13 lazy dogs"
    HeadlessApp.run(entry) { app =>
      val typed = app.key("tab").flatMap(_ => app.typeText(text))
      val upper = text.map(_.toUpper)
      Result.all(
        List(
          typed ==== Right(()),
          app.field("Name") ==== shown(upper, text.length, text.length),
          entry.last.get.text ==== upper,
          entry.last.get.seen.length ==== text.length,
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testSiblings: Result = {
    val entry = new TestApp {

      /** Each Enter changes the elements around the field. */
      override def content(model: Model): Element[Msg] = {
        val name          = field(model.copy(text = "abcd")).key(Key("name"))
        def other(n: Int) = div(text(s"other ${n.show}")).key(n)
        val children      = model.log.length match {
          case 0 => List(name)
          case 1 => List(other(1), other(2), name)
          case 2 => List(other(2), name, other(1))
          case _ => List(name, other(3))
        }
        div(children*)
      }
    }
    HeadlessApp.run(entry) { app =>
      val select = List("tab", "left", "shift-left", "shift-left").traverse_(app.key(_))
      val node   = app.fieldNode("Name")
      val states = List.fill(3)(app.key("enter").map(_ => (app.field("Name"), app.fieldNode("Name"), app.focused)))
      Result.all(
        List(
          select ==== Right(()),
          Result.assert(node.isDefined).log("the window shows the field"),
          states ==== List.fill(3)(Right((shown("abcd", 3, 1), node, node))),
          app.treesAgree ==== true,
        )
      )
    }
  }

  def testClipboardKeys: Result = {
    val entry = new TestApp {}
    HeadlessApp.run(entry) { app =>
      def after(keys: String*): Either[gpui4s.runtime.BackendError, (Option[String], String)] =
        keys.toList.traverse_(app.key(_)).map(_ => (app.field("Name").map(_.text), app.clipboard))
      val typed = app.key("tab").flatMap(_ => app.typeText("ab"))
      Result.all(
        List(
          typed ==== Right(()),
          after("cmd-a", "cmd-c") ==== Right((Some("ab"), "ab")),
          after("right", "cmd-v") ==== Right((Some("abab"), "ab")),
          after("shift-left", "cmd-x") ==== Right((Some("aba"), "b")),
          after("cmd-z") ==== Right((Some("abab"), "b")),
          after("cmd-z", "cmd-z") ==== Right((Some(""), "b")),
          after("shift-cmd-z") ==== Right((Some("ab"), "b")),
          entry.last.get.text ==== "ab",
          app.setClipboard("한\n글") ==== Right(()),
          after("end", "cmd-v").map { case (text, _) => text } ==== Right(Some("ab한 글")),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testCommands: Result = {
    val entry = new TestApp {
      override def content(model: Model): Element[Msg] =
        div(
          field(model),
          button("Copy").onClick(Msg.Copy),
          button("Read").onClick(Msg.Read),
          text(model.log.reverse.mkString(" ")),
        )
    }
    HeadlessApp.run(entry) { app =>
      val empty   = app.click("Read").map(_ => app.drawnTexts.lastOption)
      val copy    = app.key("tab").flatMap(_ => app.typeText("복사")).flatMap(_ => app.click("Copy"))
      val copied  = app.clipboard
      val another = app.setClipboard("other app").flatMap(_ => app.click("Read"))
      Result.all(
        List(
          List(copy, another).sequence_ ==== Right(()),
          empty ==== Right(Some("nothing")),
          copied ==== "복사",
          app.drawnTexts.lastOption ==== Some("nothing other app"),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testEnter: Result = {
    val entry = new TestApp {}
    HeadlessApp.run(entry) { app =>
      val typed = app.key("tab").flatMap(_ => app.typeText("ab")).flatMap(_ => app.key("enter"))
      val empty = app.field("Name")
      val undo  = app.key("cmd-z")
      Result.all(
        List(
          List(typed, undo).sequence_ ==== Right(()),
          empty ==== shown("", 0, 0),
          app.field("Name") ==== shown("", 0, 0),
          entry.last.get.log ==== List("ab"),
        )
      )
    }
  }

  private enum Act derives CanEqual {
    case Type(text: String)
    case Press(key: String)
    case Compose(text: String)
    case Commit(text: String)
  }

  private def genAct: Gen[Act] = {
    val text = Gen.string(Gen.element1('a', 'b', ' ', '한', '1'), Range.linear(1, 3))
    Gen.choice1(
      text.map(Act.Type(_)),
      text.map(Act.Compose(_)),
      text.map(Act.Commit(_)),
      Gen
        .element1(
          "left",
          "right",
          "shift-left",
          "shift-right",
          "alt-left",
          "home",
          "end",
          "backspace",
          "delete",
          "cmd-a",
          "cmd-c",
          "cmd-x",
          "cmd-v",
          "cmd-z",
          "shift-cmd-z",
        )
        .map(Act.Press(_)),
    )
  }

  /** `update` accepts at most 6 characters and no digit, so it changes many texts. */
  def testRandom: Property =
    for {
      acts <- Gen.list(genAct, Range.linear(0, 25)).log("acts")
    } yield {
      val entry = new TestApp {
        override def accept(typed: String): String = typed.filterNot(_.isDigit).take(6)
      }
      HeadlessApp.run(entry) { app =>
        val done = (app.key("tab") :: acts.map {
          case Act.Type(text) => app.typeText(text)
          case Act.Press(key) => app.key(key)
          case Act.Compose(text) => app.compose(text)
          case Act.Commit(text) => app.commit(text)
        } ::: List(app.commit(""))).sequence_
        Result.all(
          List(
            done ==== Right(()),
            app.field("Name").map(_.text) ==== Some(entry.last.get.text),
            app.field("Name").map(_.marked) ==== Some(""),
            entry.errors.get ==== List.empty,
            app.treesAgree ==== true,
          )
        )
      }
    }

}
