package gpui4s.web.test

import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import scala.concurrent.Future

/** An app that uses each feature that only the desktop has. Keys start each use, and the page gets each result.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object MissingTestApp extends Gpui4sApp[Future, MissingTestApp.Model, MissingTestApp.Msg] {

  /** @param menus   how often the menus of the app changed. They are the standard ones for 0
    * @param windows the extra windows
    */
  final case class Model(menus: Int, windows: List[Int])

  enum Msg {
    case OpenFolders
    case ChooseSavePath
    case ChangeMenus
    case OpenWindow
    case CloseWindow(id: Int)
    case Log(line: String)
  }

  private val keys: List[(String, Msg)] = List(
    "d" -> Msg.OpenFolders,
    "s" -> Msg.ChooseSavePath,
    "m" -> Msg.ChangeMenus,
    "e" -> Msg.OpenWindow,
  )

  override def window: WindowOptions = WindowOptions.titled("Missing test")

  override def windows(model: Model): List[AppWindow[Msg]] = model.windows.map { id =>
    AppWindow(id, WindowOptions.titled(s"Window ${id.show}"), Msg.CloseWindow(id))(text("extra"))
  }

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  override def keyBindings(model: Model): List[KeyBinding] =
    keys.map { case (key, _) => KeyBinding(Shortcut.secondary(KeyName(key)), Action(key)) }

  override def menus(model: Model): List[Menu] =
    if (model.menus === 0) Menu.standard else List(Menu(s"Menu ${model.menus.show}")(MenuItem("Files", Action("d"))))

  override def program: Program[Future, Model, Msg] =
    Program(
      init = (Model(0, List.empty), Cmd.none),
      update = update,
      view = view,
      subscriptions = _ => Sub.none,
    )

  private def log[A](name: String)(result: Either[FileDialogError, Option[A]]): Msg =
    Msg.Log(s"$name ${result.fold(error => s"Left(${error.show})", _ => "Right")}")

  private def update(msg: Msg, model: Model): (Model, Cmd[Future, Msg]) = msg match {
    case Msg.OpenFolders => (model, Cmd.openFolders(OpenOptions.one)(log("folders")))
    case Msg.ChooseSavePath => (model, Cmd.chooseSavePath(SaveOptions.named("한글.txt"))(log("save")))
    case Msg.ChangeMenus =>
      TestPage.addEvent(s"menus ${(model.menus + 1).show}")
      (model.copy(menus = model.menus + 1), Cmd.none)
    case Msg.OpenWindow => (model.copy(windows = model.windows ::: List(model.windows.length)), Cmd.none)
    case Msg.CloseWindow(id) =>
      TestPage.addEvent(s"closed ${id.show}")
      (model.copy(windows = model.windows.filterNot(_ === id)), Cmd.none)
    case Msg.Log(line) =>
      TestPage.addEvent(line)
      (model, Cmd.none)
  }

  private def view(model: Model): Element[Msg] = {
    val root = keys.foldLeft[Element.Div[Msg]](div.size(Fraction(1f)).bg(Color.rgb(0xffffff)).p(20.px)) {
      case (element, (key, msg)) => element.onAction(Action(key), msg)
    }
    root(text(s"Missing test ${model.menus.show}"))
  }

}
