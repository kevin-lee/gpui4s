package counter

import cats.Id
import gpui4s.ui.*

/** The counter in a real window: `sbt counterNative/run`.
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
