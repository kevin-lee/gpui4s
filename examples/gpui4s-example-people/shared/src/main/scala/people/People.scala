package people

import cats.Eq
import cats.derived.*
import cats.syntax.all.*
import gpui4s.core.FlexFactor
import gpui4s.ui.*

/** A list of 100000 people with a note for each one. It shows a virtual list, actions and key bindings.
  *
  * The keys, with Command on macOS and Control on the other platforms:
  *
  *   - Command+F goes to the search field.
  *   - Command+Enter adds a person at the top.
  *   - Command+D removes the person whose note has the focus. The row handles this action, so nothing happens when the
  *     focus is somewhere else.
  *   - Escape empties the search field.
  *
  * A note that a person typed is in the model. Its text field keeps the cursor and undo as long as the person is in the
  * list, also when the row is far away from the view. A new search makes a new list, and the fields start again.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object People {

  final case class Person(id: Int, name: String) derives Eq

  /** @param searches the number of searches until now
    * @param shown    the people that the search finds. It is in the model, because a search in all names is too slow for
    *                 each `view`
    * @param notes    the note of each person who has one
    * @param nextId   the ID of the next person. An ID is never used again
    */
  final case class Model(
    query: String,
    searches: Int,
    people: Vector[Person],
    shown: Vector[Person],
    notes: Map[Int, String],
    nextId: Int,
  )

  enum Msg {
    case ChangeQuery(text: String)
    case ChangeNote(id: Int, text: String)
    case Search
    case ClearSearch
    case Add
    case Remove(id: Int)
  }

  /** The names that [[keyBindings]] and [[view]] share. */
  object Actions {
    val Search: Action      = Action("search")
    val ClearSearch: Action = Action("clear-search")
    val Add: Action         = Action("add")
    val Remove: Action      = Action("remove")
  }

  /** A browser keeps Command+N, Command+T and Command+W for itself, so an app for a browser needs other keys. */
  def keyBindings: List[KeyBinding] = List(
    KeyBinding(Shortcut.secondary(KeyName("f")), Actions.Search),
    KeyBinding(Shortcut.key(KeyName.Escape), Actions.ClearSearch),
    KeyBinding(Shortcut.secondary(KeyName.Enter), Actions.Add),
    KeyBinding(Shortcut.secondary(KeyName("d")), Actions.Remove),
  )

  val Count: Int = 100000

  private val names: Vector[String] =
    for {
      family <- Vector("Kim", "Lee", "Park", "Smith", "Garcia", "Tanaka", "Müller")
      first  <- Vector("Ada", "Alan", "하늘", "Grace", "Hana", "민준", "Sofia", "Yuki", "Erik")
    } yield s"$first $family"

  val initial: Model = {
    val people = Iterator.continually(names).flatten.take(Count).zipWithIndex.map {
      case (name, index) => Person(index + 1, s"$name ${(index + 1).show}")
    }
    found(Model("", 0, people.toVector, Vector.empty, Map.empty, Count + 1))
  }

  private def search(query: String, model: Model): Model =
    found(model.copy(query = query, searches = model.searches + 1))

  /** Searches again, because the query or the people changed. */
  private def found(model: Model): Model = {
    val people = model.people
    val words  = model.query.map(_.toLower).split(' ').toList.filter(_.nonEmpty)
    val shown  =
      if (words.isEmpty) people
      else
        people.filter { person =>
          val name = person.name.map(_.toLower)
          words.forall(name.contains)
        }
    model.copy(shown = shown)
  }

  def update[F[*]](msg: Msg, model: Model): (Model, Cmd[F, Msg]) = msg match {
    case Msg.ChangeQuery(text) => (search(text, model), Cmd.none)
    case Msg.ChangeNote(id, text) => (model.copy(notes = model.notes.updated(id, text)), Cmd.none)
    case Msg.Search => (model, Cmd.focus(searchHandle))
    case Msg.ClearSearch => (search("", model), Cmd.none)
    case Msg.Add =>
      val person = Person(model.nextId, s"New person ${model.nextId.show}")
      (found(model.copy(people = person +: model.people, nextId = model.nextId + 1)), Cmd.none)
    case Msg.Remove(id) =>
      val people = model.people.filterNot(_.id === id)
      // The focus goes away with the row, and the search field is always there.
      (found(model.copy(people = people, notes = model.notes - id)), Cmd.focus(searchHandle))
  }

  private[people] val searchHandle: FocusHandle = FocusHandle(Key("search"))

  def view(model: Model): Element[Msg] =
    div
      .flex
      .flexCol
      .gap(12.px)
      .p(20.px)
      .size(Fraction(1f))
      .bg(Color.rgb(0xf5f5f5))
      .textColor(Color.rgb(0x212121))
      .textSize(16.px)
      // The first element of the window, so these actions work with each focus, and with none.
      .onAction(Actions.Search, Msg.Search)
      .onAction(Actions.ClearSearch, Msg.ClearSearch)
      .onAction(Actions.Add, Msg.Add)(
        div
          .flex
          .itemsCenter
          .gap(12.px)(
            field(model.query)
              .placeholder("Search")
              .flexGrow(FlexFactor(1f))
              .trackFocus(searchHandle)
              .onTextChanged(Msg.ChangeQuery(_)),
            button("Add")
              .cursorPointer
              .px(20.px)
              .py(6.px)
              .bg(Color.rgb(0x2e7d32))
              .textColor(Color.rgb(0xffffff))
              .rounded(6.px)
              .hover(Style.empty.bg(Color.rgb(0x1b5e20)))
              .onClick(Msg.Add),
          ),
        text(s"${model.shown.length.show} of ${model.people.length.show} people"),
        virtualList(model.shown, RowHeight)(_.id)(person => row(person, model.notes.getOrElse(person.id, "")))
          .flexGrow(FlexFactor(1f))
          .flexBasis(0.px)
          .rounded(6.px)
          .bg(Color.rgb(0xffffff))
          // A list keeps its scroll offset. With a new key, it is a new list, so the result of a search starts at the top.
          .key(model.searches),
        text("Command or Control: F searches, Enter adds, D removes the person of the note. Escape ends the search."),
      )

  private val RowHeight: Pixels = 40.px

  /** The row knows its person, so it handles the action with the ID. */
  private def row(person: Person, note: String): Element[Msg] =
    memo((person, note)) {
      case (person, note) =>
        div
          .flex
          .itemsCenter
          .gap(12.px)
          .h(RowHeight)
          .px(12.px)
          .bg(Color.rgb(if (person.id % 2 === 0) 0xffffff else 0xf0f4f8))
          .inFocus(Style.empty.bg(Color.rgb(0xfff3c4)))
          .onAction(Actions.Remove, Msg.Remove(person.id))(
            div.w(200.px)(text(person.name)),
            field(note)
              .placeholder("Note")
              .flexGrow(FlexFactor(1f))
              .onTextChanged(Msg.ChangeNote(person.id, _)),
          )
    }

  private def field(content: String): Element.TextField[Nothing] =
    textField(content)
      .px(8.px)
      .py(4.px)
      .bg(Color.rgb(0xffffff))
      .rounded(6.px)
      .border(2.px)
      .borderColor(Color.rgb(0xbdbdbd))
      .focus(Style.empty.borderColor(Color.rgb(0x1565c0)))

}
