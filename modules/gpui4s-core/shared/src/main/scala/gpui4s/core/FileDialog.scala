package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}

/** How many files or folders a person can select. */
enum PathCount derives Eq, Show {
  case One
  case Many
}

/** What the dialog of `Cmd.openFiles` and `Cmd.openFolders` lets a person do:
  * {{{
  * Cmd.openFiles(OpenOptions.many.button("Import"))(Msg.Opened(_))
  * }}}
  *
  * GPUI has no filter for the types of files and no folder for the start, so the app must check what it gets. A browser
  * ignores the label of the button.
  *
  * @param buttonLabel the label of the button that ends the dialog. `None` gives the one of the platform
  * @author Kevin Lee
  * @since 2026-12-31
  */
final case class OpenOptions(count: PathCount, buttonLabel: Option[String]) derives Eq, Show
object OpenOptions {

  val one: OpenOptions  = OpenOptions(PathCount.One, none)
  val many: OpenOptions = OpenOptions(PathCount.Many, none)

  extension (options: OpenOptions) {
    def button(label: String): OpenOptions = options.copy(buttonLabel = label.some)
  }
}

/** What the dialog of `Cmd.saveFile` and `Cmd.chooseSavePath` shows first: `SaveOptions.named("cards.txt")`. A browser
  * uses only the name.
  *
  * @param folder the folder at the start. `None` gives the one of the platform
  * @param name   the name in the field. `None` gives the one of the platform
  */
final case class SaveOptions(folder: Option[FilePath], name: Option[String]) derives Eq, Show
object SaveOptions {

  val default: SaveOptions = SaveOptions(none, none)

  def named(name: String): SaveOptions = SaveOptions(none, name.some)

  extension (options: SaveOptions) {
    def in(folder: FilePath): SaveOptions = options.copy(folder = folder.some)
  }
}

/** Why a file dialog gives no file. A person who cancels the dialog is not an error. */
enum FileDialogError derives Eq, Show {

  /** The platform does not have this dialog. A browser has none for folders, and none that gives the path of a new file. */
  case Unavailable

  /** The path is not valid Unicode, so a `FilePath` cannot have it. `path` shows a replacement character for each wrong
    * part, and does not open the file.
    */
  case NotUnicode(path: String)

  /** The platform could not show the dialog. `reason` is its text. */
  case Failed(reason: String)

  /** The browser refused the dialog, because the person did not click or press a key shortly before, or because a dialog
    * already used that click.
    */
  case NotAllowed
}
