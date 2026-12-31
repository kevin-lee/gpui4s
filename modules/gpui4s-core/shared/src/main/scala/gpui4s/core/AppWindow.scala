package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** An extra window of an app, beside the main one. All windows show the same model.
  *
  * `windows(model)` of the app gives the ones that are open:
  *
  * {{{
  * override def windows(model: Model): List[AppWindow[Msg]] =
  *   model.open.map(note => AppWindow(note.id, WindowOptions.titled(note.title), Msg.Close(note.id))(noteView(note)))
  * }}}
  *
  * A window opens when its key comes into the list, and closes when the key goes away. While the key stays, the window
  * stays, and its title and its content follow the model.
  *
  * @param key     the name of the window. No other window in the list can have it
  * @param options the size counts only when the window opens
  * @param onClose the message when a person wants to close the window. The window stays open until `windows` does not
  *                give it any more, so an app can ask about unsaved work first. It also comes when the window did not
  *                open. So the model does not keep a window that does not exist
  * @author Kevin Lee
  * @since 2027-01-01
  */
final case class AppWindow[+Msg](key: Key, options: WindowOptions, onClose: Msg, view: Element[Msg])
object AppWindow {
  def apply[K: ToKey, Msg](key: K, options: WindowOptions, onClose: Msg)(view: Element[Msg]): AppWindow[Msg] =
    AppWindow(summon[ToKey[K]].toKey(key), options, onClose, view)
}

/** A window that a command is for. */
enum WindowTarget derives Eq, Show {

  /** The window of `AppEntry.window`. */
  case Main

  /** The [[AppWindow]] with this key. */
  case Extra(key: Key)
}
