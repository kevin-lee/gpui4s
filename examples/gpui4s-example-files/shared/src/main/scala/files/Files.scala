package files

import cats.syntax.all.*
import gpui4s.core.FlexFactor
import gpui4s.ui.*

/** A list of text files. A person opens them with File > Open or drags them into the window, and saves the list with
  * File > Save As. The model, the messages and the functions do not know how a platform reads and writes a file.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object Files {

  /** @param lines the number of lines, or the reason why the app could not read the file */
  final case class Entry(path: FilePath, lines: Either[String, Int])

  /** If a file dialog is open. The app wants only one at a time. */
  enum Dialog {
    case Open
    case Closed
  }

  /** @param title  the name of the list, and of the file that the save dialog suggests
    * @param clicks a counter that shows that the window reacts while a dialog is open
    */
  final case class Model(title: String, entries: List[Entry], status: String, dialog: Dialog, clicks: Int)

  enum Msg {
    case ChangeTitle(title: String)
    case Open
    case Opened(result: Either[FileDialogError, Option[List[FilePath]]])
    case Add(paths: List[FilePath])
    case Read(entries: List[Entry])
    case SaveAs
    case SaveTo(result: Either[FileDialogError, Option[FilePath]])
    case Saved(path: FilePath, result: Either[Throwable, Unit])
    case Clear
    case Click
  }

  /** The names that [[keyBindings]], [[menus]] and [[view]] share. */
  object Actions {
    val Open: Action   = Action("open")
    val SaveAs: Action = Action("save-as")
    val Clear: Action  = Action("clear")
  }

  val initial: Model = Model("", List.empty, "No files yet", Dialog.Closed, 0)

  def keyBindings: List[KeyBinding] = List(
    KeyBinding(Shortcut.secondary(KeyName("o")), Actions.Open),
    KeyBinding(Shortcut.secondary(KeyName("s")), Actions.SaveAs),
  )

  /** The menus of a platform with a menu bar. "Edit" works on the text field. */
  def menus: List[Menu] = List(
    Menu.app,
    Menu("File")(
      MenuItem("Open...", Actions.Open),
      MenuItem("Save As...", Actions.SaveAs),
      MenuItem.separator,
      MenuItem("Clear the List", Actions.Clear),
    ),
    Menu.edit,
    Menu.window,
  )

  /** @param read  gives the text of a file. It runs slow work, so it must not use the User Interface (UI) thread
    * @param write writes a text into a file. A close asks the person first while it runs
    */
  def update[F[*]](
    read: List[FilePath] => F[List[Entry]],
    write: (FilePath, String) => F[Unit],
  )(msg: Msg, model: Model): (Model, Cmd[F, Msg]) = msg match {
    case Msg.ChangeTitle(title) => (model.copy(title = title), Cmd.none)
    case Msg.Click => (model.copy(clicks = model.clicks + 1), Cmd.none)
    case Msg.Clear => (model.copy(entries = List.empty, status = initial.status), Cmd.none)
    case Msg.Open => dialog(model)(Cmd.openFiles(OpenOptions.many)(Msg.Opened(_)))
    case Msg.SaveAs => dialog(model)(Cmd.saveFile(SaveOptions.named(fileName(model)))(Msg.SaveTo(_)))
    case Msg.Opened(result) =>
      val closed = model.copy(dialog = Dialog.Closed)
      result match {
        case Right(Some(paths)) => add(paths, closed)(read)
        case Right(None) => (closed.copy(status = "Open: cancelled"), Cmd.none)
        case Left(error) => (closed.copy(status = s"Open: ${reasonOf(error)}"), Cmd.none)
      }
    case Msg.Add(paths) => add(paths, model)(read)
    case Msg.Read(entries) =>
      val known = entries.map(_.path)
      val all   = model.entries.filterNot(entry => known.contains(entry.path)) ::: entries
      (model.copy(entries = all, status = s"Files: ${all.length.show}"), Cmd.none)
    case Msg.SaveTo(result) =>
      val closed = model.copy(dialog = Dialog.Closed)
      result match {
        case Right(Some(path)) =>
          (closed.copy(status = "Saving"), Cmd.attempt(write(path, textOf(model)))(Msg.Saved(path, _)).askBeforeClose)
        case Right(None) => (closed.copy(status = "Save: cancelled"), Cmd.none)
        case Left(error) => (closed.copy(status = s"Save: ${reasonOf(error)}"), Cmd.none)
      }
    case Msg.Saved(path, Right(())) => (model.copy(status = s"Saved: ${path.name}"), Cmd.none)
    case Msg.Saved(path, Left(cause)) =>
      (model.copy(status = s"Not saved: ${path.name}: ${cause.getMessage}"), Cmd.none)
  }

  private def dialog[F[*]](model: Model)(cmd: Cmd[F, Msg]): (Model, Cmd[F, Msg]) = model.dialog match {
    case Dialog.Open => (model, Cmd.none)
    case Dialog.Closed => (model.copy(dialog = Dialog.Open), cmd)
  }

  private def add[F[*]](paths: List[FilePath], model: Model)(
    read: List[FilePath] => F[List[Entry]]
  ): (Model, Cmd[F, Msg]) =
    (
      model.copy(status = "Reading"),
      Cmd.attempt(read(paths)) {
        case Right(entries) => Msg.Read(entries)
        case Left(cause) => Msg.Read(paths.map(Entry(_, cause.getMessage.asLeft)))
      },
    )

  private def reasonOf(error: FileDialogError): String = error match {
    case FileDialogError.Unavailable => "this platform has no file dialogs"
    case FileDialogError.NotUnicode(path) => s"the path is not valid Unicode: $path"
    case FileDialogError.Failed(reason) => reason
  }

  private[files] def fileName(model: Model): String =
    s"${if (model.title.isEmpty) "files" else model.title}.txt"

  private def lineOf(entry: Entry): String = entry.lines match {
    case Right(1) => s"${entry.path.name}: 1 line"
    case Right(count) => s"${entry.path.name}: ${count.show} lines"
    case Left(reason) => s"${entry.path.name}: $reason"
  }

  /** What "Save As" writes. */
  private[files] def textOf(model: Model): String =
    (model.title :: model.entries.map(lineOf)).map(line => s"$line\n").mkString

  /** The number of lines, where the last one can have no line break. */
  def countLines(text: String): Int = text.linesIterator.length

  private val Ink: Color       = Color.rgb(0x212121)
  private val White: Color     = Color.rgb(0xffffff)
  private val Highlight: Color = Color.rgb(0x1565c0)

  def view(model: Model): Element[Msg] =
    withActions(model)(
      div
        .flex
        .flexCol
        .gap(12.px)
        .p(20.px)
        .size(Fraction(1f))
        .bg(Color.rgb(0xf5f5f5))
        .textColor(Ink)
        .textSize(16.px)
    )(
      textField(model.title)
        .placeholder("Name of the list")
        .px(8.px)
        .py(4.px)
        .bg(White)
        .rounded(6.px)
        .border(2.px)
        .borderColor(Color.rgb(0xbdbdbd))
        .focus(Style.empty.borderColor(Highlight))
        .onTextChanged(Msg.ChangeTitle(_)),
      div
        .flex
        .gap(8.px)(
          button("Open").withStyle(buttonStyle).tabIndex(0).onClick(Msg.Open),
          button("Save As").withStyle(buttonStyle).tabIndex(0).onClick(Msg.SaveAs),
          button(s"Clicks: ${model.clicks.show}").withStyle(buttonStyle).tabIndex(0).onClick(Msg.Click),
        ),
      text(model.status),
      div
        .flex
        .flexCol
        .gap(4.px)
        .flexGrow(FlexFactor(1f))
        .flexBasis(0.px)
        .p(10.px)
        .rounded(6.px)
        .bg(White)
        .overflowYScroll
        .onDrop(DragType.files)(Msg.Add(_))
        .dragOver(Style.empty.bg(Color.rgb(0xbbdefb)))(
          text("Drop text files here") :: model.entries.map(entry => text(lineOf(entry)))*
        ),
    )

  /** An action with no handler makes its menu item gray, so the items are gray while a dialog is open, and "Clear the
    * List" is gray for an empty list.
    */
  private def withActions(model: Model)(root: Element.Div[Msg]): Element.Div[Msg] = {
    val dialogs = model.dialog match {
      case Dialog.Open => root
      case Dialog.Closed => root.onAction(Actions.Open, Msg.Open).onAction(Actions.SaveAs, Msg.SaveAs)
    }
    if (model.entries.isEmpty) dialogs else dialogs.onAction(Actions.Clear, Msg.Clear)
  }

  private val buttonStyle: Style =
    Style.empty.px(20.px).py(6.px).bg(Highlight).textColor(White).rounded(6.px)

}
