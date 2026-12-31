package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** A menu in the menu bar of the platform, for example of macOS:
  * {{{
  * override def menus(model: Model): List[Menu] = List(
  *   Menu.app,
  *   Menu("File")(MenuItem("Open...", Open), MenuItem.separator, MenuItem("Save", Save)),
  *   Menu.edit,
  *   Menu.window,
  * )
  * }}}
  *
  * macOS shows the name of the process in place of the title of the first menu, so the first one should be [[Menu.app]].
  *
  * It is not the element `menu`, which shows inside the window and works on each platform.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
final case class Menu(title: String, items: List[MenuItem]) derives Eq, Show
object Menu {

  def apply(title: String)(items: MenuItem*): Menu = Menu(title, items.toList)

  /** A menu has at most this many levels of menus inside it. Deeper ones do not show. */
  val MaxLevels: Int = 8

  /** Hide, Hide Others, Show All and Quit. "Quit" does the same as the close button: while work with `askBeforeClose`
    * runs, a person gets the question first.
    */
  val app: Menu = Menu("App")(
    MenuItem.Standard("Hide", MenuCommand.Hide),
    MenuItem.Standard("Hide Others", MenuCommand.HideOthers),
    MenuItem.Standard("Show All", MenuCommand.ShowAll),
    MenuItem.Separator,
    MenuItem.Standard("Quit", MenuCommand.Quit),
  )

  /** The commands for the text field with the focus. macOS needs this menu also for Command+C and Command+V in the save
    * dialog.
    */
  val edit: Menu = Menu("Edit")(
    MenuItem.Standard("Undo", MenuCommand.Undo),
    MenuItem.Standard("Redo", MenuCommand.Redo),
    MenuItem.Separator,
    MenuItem.Standard("Cut", MenuCommand.Cut),
    MenuItem.Standard("Copy", MenuCommand.Copy),
    MenuItem.Standard("Paste", MenuCommand.Paste),
    MenuItem.Standard("Select All", MenuCommand.SelectAll),
  )

  val window: Menu = Menu("Window")(
    MenuItem.Standard("Minimize", MenuCommand.Minimize),
    MenuItem.Standard("Zoom", MenuCommand.Zoom),
    MenuItem.Separator,
    MenuItem.Standard("Close", MenuCommand.CloseWindow),
  )

  /** The menus of an app that gives no own ones. */
  val standard: List[Menu] = List(app, edit, window)
}

/** If a menu item has a check mark. */
enum MenuMark derives Eq, Show {
  case Unchecked
  case Checked
}

/** What a [[MenuItem.Standard]] does. The shim does it with no message, and knows its keys. */
enum MenuCommand derives Eq, Show {
  case Hide
  case HideOthers
  case ShowAll
  case Quit
  case Undo
  case Redo
  case Cut
  case Copy
  case Paste
  case SelectAll
  case Minimize
  case Zoom

  /** The same as the close button of the window: an extra window sends its `onClose` message. */
  case CloseWindow
}

/** A line of a [[Menu]]. `MenuItem("Save", Save)` calls an action. */
enum MenuItem derives Eq, Show {
  case Separator

  /** Calls `action`, as its keys do. The element with the focus and the elements around it get it, the inner one first.
    * With no focus, only the first element of the window can handle it. When no element handles it, the item is gray.
    *
    * The item shows the first [[KeyBinding]] of the action, when it has the Command key or the Control key or is a
    * function key. A key that types text does not show there, because macOS would then take it away from a text field.
    */
  case Call(label: String, action: Action, mark: MenuMark)

  /** Does something that the shim knows. `label` can be a translation. */
  case Standard(label: String, command: MenuCommand)
  case Submenu(menu: Menu)
}
object MenuItem {

  def apply(label: String, action: Action): MenuItem = Call(label, action, MenuMark.Unchecked)

  /** A line between 2 groups of items. */
  val separator: MenuItem = Separator

  def submenu(title: String)(items: MenuItem*): MenuItem = Submenu(Menu(title, items.toList))

  extension (item: MenuItem) {

    /** Shows a check mark, for an item that calls an action. */
    def marked(mark: MenuMark): MenuItem = item match {
      case Call(label, action, _) => Call(label, action, mark)
      case Separator | Standard(_, _) | Submenu(_) => item
    }
  }
}
