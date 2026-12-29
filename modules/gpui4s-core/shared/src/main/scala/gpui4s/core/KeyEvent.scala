package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}
import refined4s.*
import refined4s.modules.cats.derivation.*

/** The name that GPUI gives to a key: `a`, `1`, `enter` or `up`. A letter is in lower case, also with the Shift key.
  *
  * It is a different type from [[Key]], which names an element among the children of its parent.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
type KeyName = KeyName.Type
object KeyName extends Newtype[String], CatsEqShow[String] {
  val Enter: KeyName     = KeyName("enter")
  val Escape: KeyName    = KeyName("escape")
  val Space: KeyName     = KeyName("space")
  val Backspace: KeyName = KeyName("backspace")
  val Delete: KeyName    = KeyName("delete")
  val Up: KeyName        = KeyName("up")
  val Down: KeyName      = KeyName("down")
  val Left: KeyName      = KeyName("left")
  val Right: KeyName     = KeyName("right")
  val Home: KeyName      = KeyName("home")
  val End: KeyName       = KeyName("end")
  val PageUp: KeyName    = KeyName("pageup")
  val PageDown: KeyName  = KeyName("pagedown")
}

/** A key, with the modifier keys that a person held.
  *
  * @param char the text that the key types, for example `A` for the key `a` with the Shift key. It is `None` for a key
  *             that types nothing
  */
final case class Keystroke(key: KeyName, char: Option[String], modifiers: Set[ModifierKey]) derives Eq, Show

/** If a key went down now, or was down before. */
enum KeyPress derives Eq, Show {
  case New

  /** The keyboard repeats a key that a person holds down. */
  case Held
}

/** A key went down while the element, or an element inside it, had the focus. */
final case class KeyDownEvent(keystroke: Keystroke, press: KeyPress) derives Eq, Show

/** A key went up while the element, or an element inside it, had the focus. */
final case class KeyUpEvent(keystroke: Keystroke) derives Eq, Show
