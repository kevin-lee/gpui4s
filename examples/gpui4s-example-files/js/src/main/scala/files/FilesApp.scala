package files

import cats.Id
import gpui4s.ui.*

/** The list of files in a browser. `sbt filesJS/webPage` makes the page and prints how to open it.
  *
  * A page has no menu bar, so `onError` writes 1 line for the menus to the console.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object FilesApp extends Gpui4sApp[Id, Files.Model, Files.Msg] {

  override def window: WindowOptions = WindowOptions("Files", 640.px, 480.px)

  override def keyBindings(model: Files.Model): List[KeyBinding] = Files.keyBindings

  override def menus(model: Files.Model): List[Menu] = Files.menus

  override def program: Program[Id, Files.Model, Files.Msg] = Files.program

}
