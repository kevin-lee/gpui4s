package people

import cats.Id
import gpui4s.ui.*

/** The list of people, with the same source for the desktop and for a browser. `sbt peopleNative/run` opens a real window,
  * and `sbt peopleJS/webPage` makes a page and prints how to open it.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object PeopleApp extends Gpui4sApp[Id, People.Model, People.Msg] {

  override def window: WindowOptions = WindowOptions("People", 640.px, 600.px)

  override def keyBindings(model: People.Model): List[KeyBinding] = People.keyBindings

  override def program: Program[Id, People.Model, People.Msg] =
    Program(
      init = (People.initial, Cmd.none),
      update = People.update,
      view = People.view,
      subscriptions = _ => Sub.none,
    )

}
