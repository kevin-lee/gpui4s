package counter

import cats.Id
import gpui4s.ui.*

/** The counter, with the same source for the desktop and for a browser. `sbt counterNative/run` opens a real window, and
  * `sbt counterJS/webPage` makes a page and prints how to open it.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object CounterApp extends Gpui4sApp[Id, Counter.Model, Counter.Msg] {

  override def window: WindowOptions = WindowOptions.titled("Counter")

  override def program: Program[Id, Counter.Model, Counter.Msg] =
    Program(
      init = (Counter.Model(0), Cmd.none),
      update = Counter.update,
      view = Counter.view,
      subscriptions = _ => Sub.none,
    )

}
