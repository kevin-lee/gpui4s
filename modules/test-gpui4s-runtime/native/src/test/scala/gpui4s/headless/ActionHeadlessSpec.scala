package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.core.KeyPress
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** The actions and the key bindings, from a key in GPUI to `update`.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object ActionHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("a key binding works with no focus, and the element nearest to the focus comes first", testNearest),
    example("a text field keeps its keys, also Korean ones, and other keys call their action", testField),
    example("marked Korean text keeps all keys for the IME", testMarked),
    example("a Korean syllable with no mark stays in the text when an action comes", testUnmarked),
    example("a held key calls the action again, and Enter with an action clicks nothing", testHeld),
    example("the key bindings follow the model", testModel),
  )

  private val Search: Action = Action("search")
  private val Save: Action   = Action("save")
  private val Swap: Action   = Action("swap")
  private val Letter: Action = Action("letter")

  final private case class Model(text: String, log: List[String], isSwapped: Boolean)

  private enum Msg {
    case Typed(text: String)
    case Log(line: String)
    case Swap
  }

  final private class ActionApp extends AppEntry[Id, Model, Msg] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)
    val last: AtomicReference[Model]                = new AtomicReference(Model("", List.empty, isSwapped = false))

    /** What the app did, the first line first. */
    def log: List[String] = last.get.log.reverse

    private val field: FocusHandle = FocusHandle(Key("field"))

    override def window: WindowOptions = WindowOptions("actions", 300.px, 200.px)

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def keyBindings(model: Model): List[KeyBinding] = {
      val save = if (model.isSwapped) KeyName("d") else KeyName("s")
      List(
        KeyBinding(Shortcut.secondary(KeyName("f")), Search),
        KeyBinding(Shortcut.secondary(save), Save),
        KeyBinding(Shortcut.secondary(KeyName("j")).shift, Swap),
        KeyBinding(Shortcut.key(KeyName("n")), Letter),
        KeyBinding(Shortcut.key(KeyName("ㅎ")), Letter),
        KeyBinding(Shortcut.key(KeyName.Enter), Letter),
        KeyBinding(Shortcut.secondary(KeyName("c")), Letter),
      )
    }

    override def program: Program[Id, Model, Msg] = Program(
      init = (last.get, Cmd.none),
      update = (msg, model) => {
        val next = msg match {
          case Msg.Typed(text) => model.copy(text = text)
          case Msg.Log(line) => model.copy(log = line :: model.log)
          case Msg.Swap => model.copy(isSwapped = !model.isSwapped)
        }
        last.set(next)
        (
          next,
          msg match {
            case Msg.Log("search") => Cmd.focus(field)
            case Msg.Log(_) | Msg.Typed(_) | Msg.Swap => Cmd.none
          }
        )
      },
      view = model =>
        div(
          textField(model.text).placeholder("Name").w(200.px).trackFocus(field).onTextChanged(Msg.Typed(_)),
          button("inner").onClick(Msg.Log("click")).tabIndex(0).onAction(Save, Msg.Log("save inner")),
        )
          .onAction(Search, Msg.Log("search"))
          .onAction(Save, Msg.Log("save"))
          .onAction(Swap, Msg.Swap)
          .onAction(Letter, Msg.Log("letter")),
      subscriptions = _ => Sub.none,
    )
  }

  def testNearest: Result = {
    val entry = new ActionApp
    HeadlessApp.run(entry) { app =>
      val none    = List("cmd-s", "n").traverse_(app.key(_))
      val outer   = entry.log
      // The action moves the focus into the field.
      val search  = app.key("cmd-f")
      val focused = app.focused
      val field   = app.key("cmd-s")
      val inner   = List("tab", "cmd-s").traverse_(app.key(_))
      Result.all(
        List(
          List(none, search, field, inner).sequence_ ==== Right(()),
          outer ==== List("save", "letter"),
          focused ==== app.fieldNode("Name"),
          entry.log.drop(2) ==== List("search", "save", "save inner"),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

  def testField: Result = {
    val entry = new ActionApp
    HeadlessApp.run(entry) { app =>
      val focus = app.key("cmd-f")
      val typed = app.typeText("n ㅎn")
      val keys  = List("cmd-c", "left", "cmd-s", "ctrl-n").traverse_(app.key(_))
      Result.all(
        List(
          List(focus, typed, keys).sequence_ ==== Right(()),
          entry.last.get.text ==== "n ㅎn",
          entry.log ==== List("search", "save"),
          app.field("Name") ==== Some(HeadlessApp.Field("n ㅎn", 3, 3, "")),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testMarked: Result = {
    val entry = new ActionApp
    HeadlessApp.run(entry) { app =>
      val start  = app.key("cmd-f").flatMap(_ => app.compose("하"))
      val during = List("cmd-s", "enter", "n", "cmd-f").traverse_(app.key(_))
      val before = entry.log
      val commit = app.commit("한")
      val after  = List("cmd-s", "enter").traverse_(app.key(_))
      Result.all(
        List(
          List(start, during, commit, after).sequence_ ==== Right(()),
          before ==== List("search"),
          entry.log ==== List("search", "save", "letter"),
          entry.last.get.text ==== "한",
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  /** `typeText` types a Korean syllable with no mark, as macOS does. */
  def testUnmarked: Result = {
    val entry = new ActionApp
    HeadlessApp.run(entry) { app =>
      val start  = app.key("cmd-f").flatMap(_ => app.typeText("한"))
      val open   = app.field("Name")
      val save   = app.key("cmd-s")
      val closed = app.field("Name")
      val next   = app.typeText("글")
      Result.all(
        List(
          List(start, save, next).sequence_ ==== Right(()),
          open ==== Some(HeadlessApp.Field("한", 1, 1, "한")),
          closed ==== Some(HeadlessApp.Field("한", 1, 1, "")),
          entry.log ==== List("search", "save"),
          entry.last.get.text ==== "한글",
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testHeld: Result = {
    val entry = new ActionApp
    HeadlessApp.run(entry) { app =>
      val focus = List("tab", "tab").traverse_(app.key(_))
      val held  = List(KeyPress.New, KeyPress.Held, KeyPress.Held).traverse_(app.keyDown("n", _))
      val enter = app.keyUp("n").flatMap(_ => app.key("enter"))
      val space = app.key("space")
      Result.all(
        List(
          List(focus, held, enter, space).sequence_ ==== Right(()),
          app.focusedLabel ==== Some("inner"),
          entry.log ==== List("letter", "letter", "letter", "letter", "click"),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testModel: Result = {
    val entry = new ActionApp
    HeadlessApp.run(entry) { app =>
      val keys = List("cmd-d", "cmd-shift-j", "cmd-d", "cmd-s", "cmd-shift-j", "cmd-s").traverse_(app.key(_))
      Result.all(
        List(
          keys ==== Right(()),
          entry.log ==== List("save", "save"),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

}
