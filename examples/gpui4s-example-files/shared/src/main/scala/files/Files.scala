package files

import cats.Id
import cats.syntax.all.*
import gpui4s.core.FlexFactor
import gpui4s.ui.*

/** A list of text files. A person opens them with File > Open or drags them into the window, and saves the list with
  * File > Save As. The whole app is the same on the desktop and in a browser. A browser has no menu bar, so a person uses
  * the buttons and the keys there. Safari keeps Command+O for its own dialog, so only the button opens files there.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object Files {

  /** What the app knows about the content of a file. */
  enum Content {
    case Reading
    case Lines(count: Int)
    case Failed(reason: String)
  }

  final case class Entry(file: PickedFile, content: Content)

  /** If a file dialog is open. The app wants only one at a time. */
  enum Dialog {
    case Open
    case Closed
  }

  /** @param title  the name of the list, and of the file that the save dialog suggests
    * @param clicks a counter that shows that the window reacts while a dialog is open. A browser on macOS gives the page
    *               no click in that time
    */
  final case class Model(title: String, entries: List[Entry], status: String, dialog: Dialog, clicks: Int)

  enum Msg {
    case ChangeTitle(title: String)
    case Open
    case Opened(result: Either[FileDialogError, Option[List[PickedFile]]])
    case Add(files: List[PickedFile])
    case Read(file: PickedFile, result: Either[FileReadError, FileContent])
    case SaveAs
    case Saved(result: Either[FileSaveError, SaveResult])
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

  /** The app runs no effect of its own, so it needs only `Id`. */
  def program: Program[Id, Model, Msg] =
    Program(init = (initial, Cmd.none), update = update, view = view, subscriptions = _ => Sub.none)

  def update(msg: Msg, model: Model): (Model, Cmd[Id, Msg]) = msg match {
    case Msg.ChangeTitle(title) => (model.copy(title = title), Cmd.none)
    case Msg.Click => (model.copy(clicks = model.clicks + 1), Cmd.none)
    case Msg.Clear => (model.copy(entries = List.empty, status = initial.status), Cmd.none)
    case Msg.Open => dialog(model)(Cmd.openFiles(OpenOptions.many)(Msg.Opened(_)))
    case Msg.SaveAs =>
      dialog(model)(
        Cmd
          .saveFile(SaveOptions.named(fileName(model)), FileContent.ofText(textOf(model)))(Msg.Saved(_))
          .askBeforeClose
      )
    case Msg.Opened(result) =>
      val closed = model.copy(dialog = Dialog.Closed)
      result match {
        case Right(Some(files)) => add(files, closed)
        case Right(None) => (closed.copy(status = "Open: cancelled"), Cmd.none)
        case Left(error) => (closed.copy(status = s"Open: ${dialogReason(error)}"), Cmd.none)
      }
    case Msg.Add(files) => add(files, model)
    case Msg.Read(file, result) =>
      val content = result.fold(
        error => Content.Failed(readReason(error)),
        content => Content.Lines(countLines(content.text)),
      )
      val entries = model.entries.map(entry => if (entry.file === file) entry.copy(content = content) else entry)
      (withEntries(model, entries), Cmd.none)
    case Msg.Saved(result) => (model.copy(dialog = Dialog.Closed, status = savedText(result)), Cmd.none)
  }

  private def dialog(model: Model)(cmd: Cmd[Id, Msg]): (Model, Cmd[Id, Msg]) = model.dialog match {
    case Dialog.Open => (model, Cmd.none)
    case Dialog.Closed => (model.copy(dialog = Dialog.Open), cmd)
  }

  /** What makes 2 files the same one for a person. A browser gives no path, so there it is the name. */
  private def placeOf(file: PickedFile): String = file.path.fold(file.name)(_.value)

  /** A file that comes again replaces its first entry. */
  private def add(files: List[PickedFile], model: Model): (Model, Cmd[Id, Msg]) = {
    val places = files.map(placeOf)
    val others = model.entries.filterNot(entry => places.contains(placeOf(entry.file)))
    (
      withEntries(model, others ::: files.map(Entry(_, Content.Reading))),
      files.map(file => Cmd.readFile[Id, Msg](file)(Msg.Read(file, _))).combineAll,
    )
  }

  private def withEntries(model: Model, entries: List[Entry]): Model = {
    val isReading = entries.exists(_.content match {
      case Content.Reading => true
      case Content.Lines(_) | Content.Failed(_) => false
    })
    model.copy(entries = entries, status = if (isReading) "Reading" else s"Files: ${entries.length.show}")
  }

  private def dialogReason(error: FileDialogError): String = error match {
    case FileDialogError.Unavailable => "this platform does not have this dialog"
    case FileDialogError.NotUnicode(path) => s"the path is not valid Unicode: $path"
    case FileDialogError.Failed(reason) => reason
    case FileDialogError.NotAllowed => "the browser allows it only after a click or a key"
  }

  private def readReason(error: FileReadError): String = error match {
    case FileReadError.TooLarge(size, limit) => s"${size.value.show} bytes are more than ${limit.value.show}"
    case FileReadError.IsFolder => "a folder"
    case FileReadError.NotReadable(_) => "cannot be read"
  }

  private def savedText(result: Either[FileSaveError, SaveResult]): String = result match {
    case Right(SaveResult.Cancelled) => "Save: cancelled"
    case Right(SaveResult.Saved(path)) => s"Saved: ${path.name}"
    case Right(SaveResult.Downloading(name)) => s"The browser downloads: $name"
    case Left(FileSaveError.NoPlace(error)) => s"Save: ${dialogReason(error)}"
    case Left(FileSaveError.NotWritten(name, reason)) => s"Not saved: $name: $reason"
  }

  private[files] def fileName(model: Model): String =
    s"${if (model.title.isEmpty) "files" else model.title}.txt"

  private def lineOf(entry: Entry): String = {
    val content = entry.content match {
      case Content.Reading => "reading"
      case Content.Lines(1) => "1 line"
      case Content.Lines(count) => s"${count.show} lines"
      case Content.Failed(reason) => reason
    }
    s"${entry.file.name}: $content"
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
