package gpui4s.core

/** A Model-View-Update (MVU) app. `update`, `view` and `subscriptions` are pure functions.
  *
  * @param init          the first model, and the work that starts when the window is open
  * @param update        gives the next model for a message, and the work that starts after it
  * @param view          describes the User Interface (UI) for a model
  * @param subscriptions the event sources of a model. This version has no event source
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class Program[F[*], Model, Msg](
  init: (Model, Cmd[F, Msg]),
  update: (Msg, Model) => (Model, Cmd[F, Msg]),
  view: Model => Element[Msg],
  subscriptions: Model => Sub[Msg],
)

/** Event sources that last, for example a timer. This version has none. */
enum Sub[+Msg] {
  case Empty
}
object Sub {
  def none[Msg]: Sub[Msg] = Sub.Empty
}
