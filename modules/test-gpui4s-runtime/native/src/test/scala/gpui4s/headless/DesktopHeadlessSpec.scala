package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.runtime.{BackendError, RuntimeError}
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** The file dialogs, the menus of the platform and the files from outside, from GPUI to `update`.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object DesktopHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("a dialog gives the paths with Korean text and spaces, and the app works while it is open", testOpen),
    example("a cancelled dialog is not an error, and a save dialog gives one path", testSave),
    example("files from another app arrive with Korean text and spaces", testDrop),
    example("the menus show the keys, and an item with no handler is gray", testMenus),
    example("the menus and the keys of an item follow the model", testModel),
    example("a menu item calls its action, and the edit menu changes a text field", testClick),
    example("a menu takes no key from marked Korean text, and a click finishes the text", testMarked),
    example("Quit shows the question while marked work runs", testQuit),
    example("an app has the standard menus", testStandard),
  )

  private val Open: Action  = Action("open")
  private val Save: Action  = Action("save")
  private val Close: Action = Action("close")

  final private case class Model(text: String, log: List[String])

  private enum Msg {
    case Typed(text: String)
    case Log(line: String)
    case Open
    case Save
  }

  final private class DesktopApp extends AppEntry[Id, Model, Msg] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)
    val last: AtomicReference[Model]                = new AtomicReference(Model("", List.empty))

    /** What the app did, the first line first. */
    def log: List[String] = last.get.log.reverse

    override def window: WindowOptions = WindowOptions("desktop", 300.px, 200.px)

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def keyBindings(model: Model): List[KeyBinding] = List(
      KeyBinding(Shortcut.secondary(KeyName(if (model.text === "k") "k" else "s")), Save),
      KeyBinding(Shortcut.key(KeyName("o")), Open),
    )

    override def menus(model: Model): List[Menu] = List(
      Menu("파일")(
        MenuItem("열기", Open),
        MenuItem(if (model.text === "k") "Save it" else "Save", Save),
        MenuItem("Close", Close),
      ),
      Menu.edit,
    )

    private def pathsOf(files: List[PickedFile]): List[FilePath] = files.flatMap(_.path)

    private def lineOf(result: Either[FileDialogError, Option[List[FilePath]]]): Msg = Msg.Log(result match {
      case Right(None) => "cancelled"
      case Right(Some(paths)) => paths.map(_.value).mkString("|")
      case Left(error) => error.show
    })

    override def program: Program[Id, Model, Msg] = Program(
      init = (last.get, Cmd.none),
      update = (msg, model) => {
        val (next, cmd) = msg match {
          case Msg.Typed(text) => (model.copy(text = text), Cmd.none[Id, Msg])
          case Msg.Log(line) => (model.copy(log = line :: model.log), Cmd.none[Id, Msg])
          case Msg.Open =>
            (model, Cmd.openFiles[Id, Msg](OpenOptions.many)(result => lineOf(result.map(_.map(pathsOf)))))
          case Msg.Save =>
            (
              model,
              Cmd.chooseSavePath[Id, Msg](SaveOptions.named("한글.txt"))(result => lineOf(result.map(_.map(List(_)))))
            )
        }
        last.set(next)
        (next, cmd)
      },
      view = model =>
        div
          .flex
          .flexCol
          .onAction(Open, Msg.Open)
          .onAction(Save, Msg.Save)(
            textField(model.text).placeholder("Name").w(200.px).h(30.px).onTextChanged(Msg.Typed(_)),
            button("click").h(30.px).onClick(Msg.Log("click")),
            div.h(100.px).onDrop(DragType.files)(files => Msg.Log(pathsOf(files).map(_.value).mkString("|"))),
          ),
      subscriptions = _ => Sub.none,
    )
  }

  private val korean: String = "/tmp/새 폴더/한글 파일.txt"

  private def run(test: (DesktopApp, HeadlessApp) => Result): Result = {
    val entry = new DesktopApp
    HeadlessApp.run(entry) { app =>
      val result = test(entry, app)
      Result.all(
        List(
          app.started ==== Right(()),
          result,
          entry.errors.get ==== List.empty,
          Result.assert(app.treesAgree).log("the trees differ"),
        )
      )
    }
  }

  def testOpen: Result = run { (entry, app) =>
    val opened   = app.clickMenu("파일 > 열기")
    val dialog   = app.dialog
    val clicked  = app.click("click")
    val working  = entry.log
    val answered = app.answerDialog(List(korean, "/b"))
    Result.all(
      List(
        List(opened, clicked, answered).sequence_ ==== Right(()),
        dialog ==== Some(HeadlessApp.Dialog.Open),
        working ==== List("click"),
        entry.log ==== List("click", s"$korean|/b"),
        app.dialog ==== None,
      )
    )
  }

  def testSave: Result = run { (entry, app) =>
    val first  = app.key("cmd-s")
    val dialog = app.dialog
    val cancel = app.answerDialog(List.empty)
    val second = app.key("cmd-s").flatMap(_ => app.answerDialog(List(korean)))
    Result.all(
      List(
        List(first, cancel, second).sequence_ ==== Right(()),
        dialog ==== Some(HeadlessApp.Dialog.Save),
        entry.log ==== List("cancelled", korean),
      )
    )
  }

  def testDrop: Result = run { (entry, app) =>
    val inside  = app.dropFiles(List(korean, "/a b"), 20f, 100f)
    val outside = app.dropFiles(List("/no target"), 20f, 45f)
    Result.all(
      List(List(inside, outside).sequence_ ==== Right(()), entry.log ==== List(s"$korean|/a b"))
    )
  }

  def testMenus: Result = run { (_, app) =>
    // The key `o` types text, so the menu does not show it.
    app.menuLines.take(3) ==== List("파일 > 열기", "파일 > Save [cmd-s]", "파일 > Close (gray)")
  }

  private def focusField(app: HeadlessApp): Either[BackendError, Unit] = app.key("tab")

  def testModel: Result = run { (_, app) =>
    val typed = focusField(app).flatMap(_ => app.typeText("k"))
    Result.all(
      List(typed ==== Right(()), app.menuLines.slice(1, 2) ==== List("파일 > Save it [cmd-k]"))
    )
  }

  def testClick: Result = run { (entry, app) =>
    val gray   = app.clickMenu("파일 > Close")
    val typed  = focusField(app).flatMap(_ => app.typeText("abc"))
    val edited = List("Select All", "Cut", "Paste", "Paste", "Undo").traverse_(item => app.clickMenu(s"Edit > $item"))
    val field  = app.field("Name").map(_.text)
    // The field uses this key, so the menu does not get it.
    val all    = app.keyWithMenus("cmd-a")
    Result.all(
      List(
        Result.assert(gray.isLeft).log("a gray item works"),
        List(typed, edited).sequence_ ==== Right(()),
        field ==== Some("abc"),
        entry.last.get.text ==== "abc",
        all ==== false,
        app.field("Name").map(field => (field.anchor, field.head)) ==== Some((0, 3)),
      )
    )
  }

  def testMarked: Result = run { (entry, app) =>
    val composed = focusField(app).flatMap(_ => app.compose("한"))
    val byKey    = app.keyWithMenus("cmd-s")
    val none     = (app.dialog, app.field("Name").map(_.marked))
    val clicked  = app.clickMenu("파일 > Save")
    val open     = (app.dialog, app.field("Name").map(field => (field.text, field.marked)))
    val answered = app.answerDialog(List.empty)
    Result.all(
      List(
        List(composed, clicked, answered).sequence_ ==== Right(()),
        // The menu gets the key, and the item does nothing.
        byKey ==== true,
        none ==== ((None, Some("한"))),
        open ==== ((Some(HeadlessApp.Dialog.Save), Some(("한", "")))),
        entry.last.get.text ==== "한",
        entry.log ==== List("cancelled"),
      )
    )
  }

  /** The work never ends, so a close asks. */
  final private class WorkingApp extends AppEntry[scala.concurrent.Future, Int, Int] {
    override def window: WindowOptions = WindowOptions.titled("work")

    override def program: Program[scala.concurrent.Future, Int, Int] = Program(
      init = (0, Cmd.attempt(scala.concurrent.Future.never)((_: Either[Throwable, Int]) => 1).askBeforeClose),
      update = (msg, model) => (msg + model, Cmd.none),
      view = model => div(text(model.show)),
      subscriptions = _ => Sub.none,
    )
  }

  def testQuit: Result = {
    val asked  = HeadlessApp.run(new WorkingApp) { app =>
      val clicked  = app.clickMenu("App > Quit")
      val question = app.question
      val before   = app.hasEnded
      val answered = app.answer(CloseQuestion.default.quitLabel)
      Result.all(
        List(
          List(clicked, answered).sequence_ ==== Right(()),
          question ==== Some(CloseQuestion.default.message),
          (before, app.hasEnded) ==== ((false, true)),
        )
      )
    }
    val direct = run { (_, app) =>
      // This app has no Quit in its menus.
      app.keyWithMenus("cmd-q") ==== false
    }
    Result.all(List(asked, direct))
  }

  def testStandard: Result = HeadlessApp.run(new WorkingApp) { app =>
    app.menuLines ==== List(
      "App > Hide [cmd-h]",
      "App > Hide Others [alt-cmd-h]",
      "App > Show All",
      "App > Quit [cmd-q]",
      "Edit > Undo [cmd-z]",
      "Edit > Redo [cmd-shift-z]",
      "Edit > Cut [cmd-x]",
      "Edit > Copy [cmd-c]",
      "Edit > Paste [cmd-v]",
      "Edit > Select All [cmd-a]",
      "Window > Minimize [cmd-m]",
      "Window > Zoom",
      "Window > Close [cmd-w]",
    )
  }

}
