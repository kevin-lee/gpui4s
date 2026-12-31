package notes

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.FlexFactor
import gpui4s.ui.*

/** A list of notes in the main window, and each open note in its own window.
  *
  *   - "Open" shows a note in a new window. When the note is open already, its window comes to the front.
  *   - A note window has a text that is not saved until Command+S or "Save". The main window shows the saved text, and
  *     the title of the note window shows the text while a person types.
  *   - The close button of a note window asks first when the text is not saved.
  *   - "Done" of a note changes in both windows at once.
  *
  * A browser allows only 1 window. There, "Open" writes 1 line to the console, and the list continues to work.
  *
  * @author Kevin Lee
  * @since 2027-01-01
  */
object Notes {

  enum Progress derives Eq, Show {
    case Open
    case Done
  }

  final case class Note(id: Int, text: String, progress: Progress) derives Eq, Show

  /** What the window of a note shows above the text. */
  enum Panel derives Eq, Show {
    case Closed
    case Menu

    /** A person wants to close the window, and the text is not saved. */
    case AskToSave
  }

  /** A note with a window.
    *
    * @param draft the text in the window
    */
  final case class Editor(note: Int, draft: String, panel: Panel) derives Eq, Show

  /** @param editors the open windows, the first one first */
  final case class Model(notes: List[Note], editors: List[Editor], nextId: Int) derives Eq, Show

  enum Msg derives Eq, Show {
    case Add
    case Open(note: Int)
    case Edit(note: Int, draft: String)
    case Save(note: Int)

    /** The close button of the window, or Command+W. */
    case Close(note: Int)
    case SaveAndClose(note: Int)
    case Discard(note: Int)
    case Toggle(note: Int)
    case Remove(note: Int)
    case ShowPanel(note: Int, panel: Panel)
    case ShowList
  }

  /** The names that [[keyBindings]], [[menus]] and the views share. */
  object Actions {
    val Add: Action      = Action("add")
    val Save: Action     = Action("save")
    val Toggle: Action   = Action("toggle")
    val ShowList: Action = Action("show-list")
  }

  val initial: Model = Model(
    List(Note(1, "Buy milk", Progress.Open), Note(2, "한글 메모", Progress.Open), Note(3, "Call Mina", Progress.Done)),
    List.empty,
    4,
  )

  def keyBindings: List[KeyBinding] = List(
    KeyBinding(Shortcut.secondary(KeyName("n")), Actions.Add),
    KeyBinding(Shortcut.secondary(KeyName("s")), Actions.Save),
    KeyBinding(Shortcut.secondary(KeyName("d")), Actions.Toggle),
    KeyBinding(Shortcut.secondary(KeyName("l")), Actions.ShowList),
  )

  /** "Save" and "Done" are gray in the main window, because only a note window handles them. */
  def menus: List[Menu] = List(
    Menu.app,
    Menu("Note")(
      MenuItem("New", Actions.Add),
      MenuItem("Save", Actions.Save),
      MenuItem("Done or Not Done", Actions.Toggle),
      MenuItem.separator,
      MenuItem("Show the List", Actions.ShowList),
    ),
    Menu.edit,
    Menu.window,
  )

  private def draftField(note: Int): FocusHandle = FocusHandle.of(note)

  def update[F[*]](msg: Msg, model: Model): (Model, Cmd[F, Msg]) = msg match {
    case Msg.Add =>
      val note = Note(model.nextId, "", Progress.Open)
      open(note, model.copy(notes = model.notes ::: List(note), nextId = model.nextId + 1))
    case Msg.Open(id) => model.notes.find(_.id === id).fold((model, Cmd.none[F, Msg]))(open(_, model))
    case Msg.Edit(id, draft) => (changeEditor(model, id)(_.copy(draft = draft, panel = Panel.Closed)), Cmd.none)
    case Msg.Save(id) => (changeEditor(saved(model, id), id)(_.copy(panel = Panel.Closed)), Cmd.none)
    case Msg.Close(id) =>
      if (hasUnsavedText(model, id)) (changeEditor(model, id)(_.copy(panel = Panel.AskToSave)), Cmd.none)
      else (closed(model, id), Cmd.none)
    case Msg.SaveAndClose(id) => (closed(saved(model, id), id), Cmd.none)
    case Msg.Discard(id) => (closed(model, id), Cmd.none)
    case Msg.Toggle(id) =>
      val changed = changeNote(model, id) { note =>
        note.copy(progress = note.progress match {
          case Progress.Open => Progress.Done
          case Progress.Done => Progress.Open
        })
      }
      (changeEditor(changed, id)(_.copy(panel = Panel.Closed)), Cmd.none)
    case Msg.Remove(id) => (closed(model.copy(notes = model.notes.filterNot(_.id === id)), id), Cmd.none)
    case Msg.ShowPanel(id, panel) => (changeEditor(model, id)(_.copy(panel = panel)), Cmd.none)
    case Msg.ShowList => (model, Cmd.bringMainToFront)
  }

  private def open[F[*]](note: Note, model: Model): (Model, Cmd[F, Msg]) =
    if (model.editors.exists(_.note === note.id))
      (model, Cmd.bringToFront(note.id))
    else
      (
        model.copy(editors = model.editors ::: List(Editor(note.id, note.text, Panel.Closed))),
        Cmd.focus(draftField(note.id)),
      )

  private def changeNote(model: Model, id: Int)(change: Note => Note): Model =
    model.copy(notes = model.notes.map(note => if (note.id === id) change(note) else note))

  private def changeEditor(model: Model, id: Int)(change: Editor => Editor): Model =
    model.copy(editors = model.editors.map(editor => if (editor.note === id) change(editor) else editor))

  private def closed(model: Model, id: Int): Model = model.copy(editors = model.editors.filterNot(_.note === id))

  private def saved(model: Model, id: Int): Model =
    model.editors.find(_.note === id).fold(model) { editor =>
      changeNote(model, id)(_.copy(text = editor.draft))
    }

  private def hasUnsavedText(model: Model, id: Int): Boolean =
    openNotes(model).exists { case (note, editor) => note.id === id && note.text =!= editor.draft }

  private def openNotes(model: Model): List[(Note, Editor)] =
    model.editors.flatMap(editor => model.notes.find(_.id === editor.note).map(note => (note, editor)))

  private val Ink: Color       = Color.rgb(0x212121)
  private val White: Color     = Color.rgb(0xffffff)
  private val Highlight: Color = Color.rgb(0x1565c0)
  private val Paper: Color     = Color.rgb(0xfff8e1)

  private val buttonStyle: Style =
    Style.empty.px(12.px).py(4.px).bg(Highlight).textColor(White).rounded(6.px)

  private def action(label: String, msg: Msg): Element.Div[Msg] =
    button(label).withStyle(buttonStyle).tabIndex(0).onClick(msg)

  private def titleOf(text: String): String = if (text.isEmpty) "New note" else text

  private def page(color: Color): Element.Div[Msg] = div
    .flex
    .flexCol
    .gap(12.px)
    .p(20.px)
    .size(Fraction(1f))
    .bg(color)
    .textColor(Ink)
    .textSize(16.px)
    .onAction(Actions.Add, Msg.Add)

  /** The main window. */
  def view(model: Model): Element[Msg] =
    page(Color.rgb(0xf5f5f5))(
      div
        .flex
        .itemsCenter
        .justifyBetween(
          text(s"Notes: ${model.notes.length.show}, open: ${model.editors.length.show}"),
          action("New", Msg.Add),
        ),
      div
        .flex
        .flexCol
        .gap(6.px)
        .flexGrow(FlexFactor(1f))
        .flexBasis(0.px)
        .overflowYScroll(model.notes.map(note => row(note).key(note.id))*),
    )

  private def row(note: Note): Element[Msg] = div
    .flex
    .itemsCenter
    .justifyBetween
    .p(8.px)
    .rounded(6.px)
    .bg(White)(
      text(s"${mark(note)} ${titleOf(note.text)}"),
      action(s"Open ${note.id.show}", Msg.Open(note.id)),
    )

  private def mark(note: Note): String = note.progress match {
    case Progress.Open => "[ ]"
    case Progress.Done => "[x]"
  }

  /** A window for each open note. */
  def windows(model: Model): List[AppWindow[Msg]] = openNotes(model).map {
    case (note, editor) =>
      AppWindow(
        note.id,
        WindowOptions(titleOf(editor.draft), 380.px, 240.px).minSize(300.px, 180.px),
        Msg.Close(note.id),
      )(noteView(note, editor))
  }

  private def noteView(note: Note, editor: Editor): Element[Msg] = {
    val id    = note.id
    val state = if (note.text === editor.draft) "Saved" else "Not saved"
    page(Paper)
      .onAction(Actions.Save, Msg.Save(id))
      .onAction(Actions.Toggle, Msg.Toggle(id))
      .onAction(Actions.ShowList, Msg.ShowList)(
        text(s"${mark(note)} $state"),
        textField(editor.draft)
          .placeholder("Write a note")
          .px(8.px)
          .py(4.px)
          .bg(White)
          .rounded(6.px)
          .border(2.px)
          .borderColor(Color.rgb(0xbdbdbd))
          .focus(Style.empty.borderColor(Highlight))
          .tabIndex(0)
          .trackFocus(draftField(id))
          .onTextChanged(Msg.Edit(id, _)),
        editor.panel match {
          case Panel.Closed => buttons(id)(List.empty)
          case Panel.Menu => buttons(id)(List(noteMenu(note)))
          case Panel.AskToSave =>
            div
              .flex
              .itemsCenter
              .gap(8.px)(
                text("Save the text?"),
                action("Save it", Msg.SaveAndClose(id)),
                action("Discard", Msg.Discard(id)),
                action("Continue", Msg.ShowPanel(id, Panel.Closed)),
              )
        },
      )
  }

  private def buttons(id: Int)(menu: List[Element[Msg]]): Element[Msg] =
    div
      .flex
      .gap(8.px)(
        action("Save", Msg.Save(id)),
        action("More", Msg.ShowPanel(id, if (menu.isEmpty) Panel.Menu else Panel.Closed))(menu*),
      )

  private def noteMenu(note: Note): Element[Msg] = {
    val toggle = note.progress match {
      case Progress.Open => "Done"
      case Progress.Done => "Not done"
    }
    menu(Placement.below)
      .onDismiss(Msg.ShowPanel(note.id, Panel.Closed))
      .flex
      .flexCol
      .p(4.px)
      .bg(White)
      .textColor(Ink)
      .rounded(6.px)
      .border(1.px)
      .borderColor(Color.rgb(0x9e9e9e))(
        List((toggle, Msg.Toggle(note.id)), ("Remove", Msg.Remove(note.id))).map {
          case (label, msg) =>
            menuItem(label)
              .px(12.px)
              .py(4.px)
              .rounded(4.px)
              .hover(Style.empty.bg(Color.rgb(0xe3f2fd)))
              .focus(Style.empty.bg(Highlight).textColor(White))
              .onClick(msg)
        }*
      )
  }

}
