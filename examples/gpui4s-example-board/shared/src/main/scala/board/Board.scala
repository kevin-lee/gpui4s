package board

import cats.Eq
import cats.derived.*
import cats.syntax.all.*
import gpui4s.core.{CanvasSize, FlexFactor}
import gpui4s.ui.*

/** A board with cards in 3 columns. It shows drag and drop, a menu, a tooltip, a transition, an animation and a canvas.
  *
  *   - Drag a card to a different place in its column, or to a different column. A drop on the upper half of a card puts
  *     the dragged one before it, and a drop on the lower half puts it after it.
  *   - The "Menu" button of a card does the same with the keyboard: Tab, Enter, the arrow keys and Escape.
  *   - The color of a card moves to its new value when it becomes important.
  *   - The chart shows the number of cards in each column.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object Board {

  enum Column(val title: String) derives Eq {
    case ToDo extends Column("To do")
    case Doing extends Column("Doing")
    case Done extends Column("Done")
  }

  final case class Card(id: Int, title: String, column: Column, important: Boolean) derives Eq

  /** @param cards the cards of all columns. In each column, they show in this order
    * @param menu  the card whose menu is open
    * @param draft the text of the field for a new card
    */
  final case class Model(cards: List[Card], menu: Option[Int], draft: String, nextId: Int) derives Eq

  /** Where a card goes. */
  enum Place derives Eq {
    case EndOf(column: Column)
    case Before(card: Int)
    case After(card: Int)
  }

  enum Msg derives Eq {
    case ChangeDraft(text: String)
    case Add
    case Move(card: Int, place: Place)
    case ToggleImportant(card: Int)
    case Remove(card: Int)
    case ToggleMenu(card: Int)
    case CloseMenu
  }

  /** The value of a drag is the ID of the card. */
  val CardDrag: DragType[Int] = DragType("card")

  val initial: Model = {
    val cards = List(
      ("Write the text", Column.ToDo),
      ("그림 그리기", Column.ToDo),
      ("Ask for a review", Column.ToDo),
      ("Fix the title", Column.Doing),
      ("Choose a name", Column.Done),
    ).zipWithIndex.map { case ((title, column), index) => Card(index + 1, title, column, important = false) }
    Model(cards, none, "", cards.length + 1)
  }

  def cardsOf(model: Model, column: Column): List[Card] = model.cards.filter(_.column === column)

  def update[F[*]](msg: Msg, model: Model): (Model, Cmd[F, Msg]) = msg match {
    case Msg.ChangeDraft(text) => (model.copy(draft = text), Cmd.none)
    case Msg.Add =>
      val title = model.draft.trim
      if (title.isEmpty) (model, Cmd.none)
      else {
        val card = Card(model.nextId, title, Column.ToDo, important = false)
        (model.copy(cards = model.cards ::: List(card), draft = "", nextId = model.nextId + 1), Cmd.none)
      }
    case Msg.Move(id, place) =>
      // The card is a new element in its new column, so its button gets the focus again.
      val command: Cmd[F, Msg] = if (model.menu.isDefined) Cmd.focus(menuButton(id)) else Cmd.none
      (model.copy(cards = moved(model.cards, id, place), menu = none), command)
    case Msg.ToggleImportant(id) =>
      val cards = model.cards.map(card => if (card.id === id) card.copy(important = !card.important) else card)
      (model.copy(cards = cards, menu = none), Cmd.none)
    case Msg.Remove(id) =>
      (model.copy(cards = model.cards.filterNot(_.id === id), menu = none), Cmd.focus(draftField))
    case Msg.ToggleMenu(id) =>
      (model.copy(menu = Option.when(!model.menu.contains(id))(id)), Cmd.none)
    case Msg.CloseMenu => (model.copy(menu = none), Cmd.none)
  }

  /** Nothing changes when a card goes before or after itself, or when one of the cards does not exist. */
  private def moved(cards: List[Card], id: Int, place: Place): List[Card] = {
    val (these, others) = cards.partition(_.id === id)

    def next(target: Int, isAfter: Boolean): Option[List[Card]] =
      these.headOption.flatMap { card =>
        others.span(_.id =!= target) match {
          case (before, at :: rest) =>
            val here = card.copy(column = at.column)
            (before ::: (if (isAfter) at :: here :: rest else here :: at :: rest)).some
          case (_, Nil) => none
        }
      }

    val result = place match {
      case Place.EndOf(column) => (others ::: these.map(_.copy(column = column))).some
      case Place.Before(target) => next(target, isAfter = false)
      case Place.After(target) => next(target, isAfter = true)
    }
    result.getOrElse(cards)
  }

  private[board] val draftField: FocusHandle = FocusHandle(Key("draft"))

  private[board] def menuButton(card: Int): FocusHandle = FocusHandle.of(card)

  private val Ink: Color       = Color.rgb(0x212121)
  private val White: Color     = Color.rgb(0xffffff)
  private val Highlight: Color = Color.rgb(0x1565c0)
  private val Important: Color = Color.rgb(0xffe082)

  /** The color of the bar in the chart, and of the line above the column. */
  def colorOf(column: Column): Color = column match {
    case Column.ToDo => Color.rgb(0xef6c00)
    case Column.Doing => Color.rgb(0x6a1b9a)
    case Column.Done => Color.rgb(0x2e7d32)
  }

  def view(model: Model): Element[Msg] =
    div
      .flex
      .flexCol
      .gap(12.px)
      .p(20.px)
      .size(Fraction(1f))
      .bg(Color.rgb(0xf5f5f5))
      .textColor(Ink)
      .textSize(16.px)(
        div
          .flex
          .itemsCenter
          .gap(12.px)(
            textField(model.draft)
              .placeholder("New card")
              .flexGrow(FlexFactor(1f))
              .px(8.px)
              .py(4.px)
              .bg(White)
              .rounded(6.px)
              .border(2.px)
              .borderColor(Color.rgb(0xbdbdbd))
              .focus(Style.empty.borderColor(Highlight))
              .trackFocus(draftField)
              .onTextChanged(Msg.ChangeDraft(_))
              .onKeyDown(KeyName.Enter, Msg.Add),
            button("Add")
              .cursorPointer
              .px(20.px)
              .py(6.px)
              .bg(Highlight)
              .textColor(White)
              .rounded(6.px)
              .tabIndex(0)
              .onClick(Msg.Add),
          ),
        div
          .flex
          .gap(12.px)
          .flexGrow(FlexFactor(1f))
          .flexBasis(0.px)(Column.values.toList.map(columnView(model, _))*),
        canvas(chart(Column.values.toList.map(column => (column, cardsOf(model, column).length)), _))
          .h(120.px)
          .bg(White)
          .rounded(6.px),
      )

  private def columnView(model: Model, column: Column): Element[Msg] = {
    val cards = cardsOf(model, column)
    div
      .flex
      .flexCol
      .gap(8.px)
      .flexGrow(FlexFactor(1f))
      .flexBasis(0.px)
      .p(10.px)
      .rounded(6.px)
      .bg(Color.rgb(0xe0e0e0))
      .overflowYScroll
      .onDrop(CardDrag)(Msg.Move(_, Place.EndOf(column)))
      .dragOver(Style.empty.bg(Color.rgb(0xbbdefb)))(
        text(s"${column.title} (${cards.length.show})") ::
          cards.map(card => cardView(card, model.menu.contains(card.id)).key(card.id))*
      )
  }

  private def cardView(card: Card, isMenuOpen: Boolean): Element.Div[Msg] = {
    val more = button("Menu")
      .px(8.px)
      .rounded(4.px)
      .cursorPointer
      .hover(Style.empty.bg(Color.rgb(0xcfd8dc)))
      .focusVisible(Style.empty.bg(Color.rgb(0xcfd8dc)))
      .trackFocus(menuButton(card.id))
      .tabIndex(0)
      .onClick(Msg.ToggleMenu(card.id))

    div
      .flex
      .itemsCenter
      .justifyBetween
      .gap(8.px)
      .p(8.px)
      .rounded(6.px)
      .border(2.px)
      .borderColor(White)
      .cursorGrab
      .bg(if (card.important) Important else White)
      .transition(300.ms, Easing.EaseInOut)
      // A card that comes into a column is a new element, so it comes in with this animation.
      .animate(Style.empty.opacity(Opacity(0.2f)), Style.empty.opacity(Opacity(1f)), 200.ms, Easing.EaseOut)
      .draggable(CardDrag, card.id)
      .onDropWith(CardDrag)((dragged, event) => Msg.Move(dragged, placeAt(card.id, event)).some)
      .dragOver(Style.empty.borderColor(Highlight))(
        text(card.title),
        if (isMenuOpen) more(cardMenu(card)) else more,
        tooltip
          .bg(Ink)
          .textColor(White)
          .px(8.px)
          .py(4.px)
          .rounded(4.px)(text(s"Card ${card.id.show}: drag it, or use its menu")),
      )
  }

  /** Before the card for its upper half, and after it for its lower half. */
  private[board] def placeAt(card: Int, event: DropEvent): Place = {
    val middle = event.target.origin.y.value + event.target.height.value / 2f
    if (event.position.y.value < middle) Place.Before(card) else Place.After(card)
  }

  private def cardMenu(card: Card): Element[Msg] = {
    val moves = Column.values.toList.filter(_ =!= card.column).map { column =>
      (s"Move to ${column.title}", Msg.Move(card.id, Place.EndOf(column)))
    }
    val items = moves ::: List(
      (if (card.important) "Not important" else "Important", Msg.ToggleImportant(card.id)),
      ("Remove", Msg.Remove(card.id)),
    )
    menu(Placement.below.end)
      .onDismiss(Msg.CloseMenu)
      .flex
      .flexCol
      .p(4.px)
      .bg(White)
      .textColor(Ink)
      .rounded(6.px)
      .border(1.px)
      .borderColor(Color.rgb(0x9e9e9e))(
        items.map {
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

  /** A bar for each column, with its number above it and its name below it. */
  private[board] def chart(counts: List[(Column, Int)], size: CanvasSize): List[Paint] = {
    val top    = 28f
    val bottom = size.height - 28f
    val most   = counts.map { case (_, count) => count }.maxOption.getOrElse(0).max(1)
    val space  = size.width / counts.length.toFloat
    val bars   = counts.zipWithIndex.flatMap {
      case ((column, count), index) =>
        val middle = space * (index.toFloat + 0.5f)
        val height = (bottom - top) * count.toFloat / most.toFloat
        List(
          Paint.rect(middle - space / 6f, bottom - height, space / 3f, height).bg(colorOf(column)).rounded(3f),
          Paint.text(count.show, middle, bottom - height - 22f).center,
          Paint.text(column.title, middle, bottom + 4f).center,
        )
    }
    bars ::: List(Paint.stroke(Path.line(12f, bottom, size.width - 12f, bottom), 2f, Ink))
  }

}
