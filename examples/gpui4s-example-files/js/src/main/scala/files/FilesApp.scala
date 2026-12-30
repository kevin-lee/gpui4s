package files

import gpui4s.ui.*

import scala.concurrent.Future

/** The list of files in a browser. `sbt filesJS/webPage` makes the page and prints how to open it.
  *
  * A browser has no file dialogs with paths, no menu bar for a page and no paths for dropped files. So the window shows
  * the typed error of each dialog, and `onError` writes 1 line for the menus and 1 for the drop target to the console.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object FilesApp extends Gpui4sApp[Future, Files.Model, Files.Msg] {

  override def window: WindowOptions = WindowOptions("Files", 640.px, 480.px)

  override def keyBindings(model: Files.Model): List[KeyBinding] = Files.keyBindings

  override def menus(model: Files.Model): List[Menu] = Files.menus

  override def program: Program[Future, Files.Model, Files.Msg] =
    Program(
      init = (Files.initial, Cmd.none),
      update = Files.update(_ => noFiles, (_, _) => noFiles),
      view = Files.view,
      subscriptions = _ => Sub.none,
    )

  /** No path arrives in a browser, so nothing calls it. */
  private def noFiles[A]: Future[A] =
    Future.failed(new UnsupportedOperationException("a browser has no paths of files"))

}
