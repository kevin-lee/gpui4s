package notes

import cats.Id
import gpui4s.ui.*

/** The notes, with the same source for the desktop and for a browser. `sbt notesNative/run` opens a real window, and
  * `sbt notesJS/webPage` makes a page and prints how to open it.
  *
  * @author Kevin Lee
  * @since 2027-01-01
  */
object NotesApp extends Gpui4sApp[Id, Notes.Model, Notes.Msg] {

  override def window: WindowOptions = WindowOptions("Notes", 460.px, 420.px).minSize(320.px, 240.px)

  override def windows(model: Notes.Model): List[AppWindow[Notes.Msg]] = Notes.windows(model)

  override def keyBindings(model: Notes.Model): List[KeyBinding] = Notes.keyBindings

  override def menus(model: Notes.Model): List[Menu] = Notes.menus

  override def program: Program[Id, Notes.Model, Notes.Msg] =
    Program(
      init = (Notes.initial, Cmd.none),
      update = Notes.update,
      view = Notes.view,
      subscriptions = _ => Sub.none,
    )

}
