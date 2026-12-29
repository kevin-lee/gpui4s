package todo

import cats.Id
import gpui4s.ui.*

/** The to-do list, with the same source for the desktop and for a browser. `sbt todoNative/run` opens a real window, and
  * `sbt todoJS/webPage` makes a page and prints how to open it.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object TodoApp extends Gpui4sApp[Id, Todo.Model, Todo.Msg] {

  override def window: WindowOptions = WindowOptions("To-do list", 480.px, 560.px)

  override def program: Program[Id, Todo.Model, Todo.Msg] =
    Program(
      init = (Todo.initial, Cmd.none),
      update = Todo.update,
      view = Todo.view,
      subscriptions = _ => Sub.none,
    )

}
