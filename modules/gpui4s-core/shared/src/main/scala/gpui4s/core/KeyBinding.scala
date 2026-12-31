package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}
import refined4s.*
import refined4s.modules.cats.derivation.*

/** The name of something that a person can do in an app, for example `Action("save")`.
  *
  * The app connects keys to the name with a [[KeyBinding]], and an element handles the name with `onAction`. So the
  * element does not know the keys, and a person can change them.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
type Action = Action.Type
object Action extends Newtype[String], CatsEqShow[String]

/** A key that a person must hold for a [[Shortcut]]. */
enum ShortcutKey derives Eq, Show {

  /** The Command key on macOS, and the Control key on the other platforms, also in a browser. */
  case Secondary
  case Control
  case Alt
  case Shift

  /** The Command key on macOS, the Windows key on Windows and the Super key on Linux. */
  case Platform
  case Function
}

/** One key, with exactly the keys that a person must hold for it.
  * {{{
  * Shortcut.key(KeyName.Escape)
  * Shortcut.secondary(KeyName("s"))       // Command+S on macOS, and Control+S on the other platforms
  * Shortcut.secondary(KeyName("s")).shift
  * }}}
  *
  * A key with Shift that types a different character than its letter has the name of that character and no Shift, for
  * example `Shortcut.key(KeyName("?"))`.
  */
final case class Shortcut(key: KeyName, modifiers: Set[ShortcutKey]) derives Eq, Show
object Shortcut {

  /** The key alone. */
  def key(key: KeyName): Shortcut = Shortcut(key, Set.empty)

  /** The key with the Command key on macOS, and with the Control key on the other platforms. */
  def secondary(key: KeyName): Shortcut = Shortcut(key, Set(ShortcutKey.Secondary))

  extension (shortcut: Shortcut) {
    def shift: Shortcut   = shortcut.holding(ShortcutKey.Shift)
    def alt: Shortcut     = shortcut.holding(ShortcutKey.Alt)
    def control: Shortcut = shortcut.holding(ShortcutKey.Control)

    def holding(key: ShortcutKey): Shortcut = shortcut.copy(modifiers = shortcut.modifiers + key)
  }
}

/** A person calls `action` with the keys of `shortcut`.
  *
  * The element with the focus and the elements around it get the action, the inner one first. The first one with
  * `onAction` for it handles it, and no other element gets the action or the key. When nothing has the focus, only the
  * first element of the window can handle it. So an `onAction` there works for the whole window.
  *
  * A text field keeps the keys that it uses, for example the letters, the arrows, and Command+C. The Input Method Editor
  * (IME) keeps all keys while its text is not finished. Tab and Shift+Tab always move the focus.
  *
  * A key with Command that ends the text of the IME also calls its action, after the text is finished. So 1 press of
  * Command+S during a Korean syllable is enough, on macOS and in a browser. When the IME does not end its text for the
  * key, no action runs. Firefox tells a page only the place of such a key, so there it has the name that it has on a
  * keyboard with the layout of the United States.
  *
  * A browser keeps some shortcuts for itself, and a page never gets them. Examples are Command+N, Command+T and Command+W
  * in Chrome, Firefox and Safari, and also Command+O, Command+L, Command+R and Command+comma in Safari. So in a browser,
  * an app also needs another way to such an action, for example a button.
  */
final case class KeyBinding(shortcut: Shortcut, action: Action) derives Eq, Show
