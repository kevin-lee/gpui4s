package todo

import cats.Eq
import cats.derived.*
import cats.syntax.all.*
import gpui4s.core.FlexFactor
import gpui4s.ui.*

/** A list of tasks that scrolls. It shows the styles for the mouse, the scroll offset and the mouse events.
  *
  * gpui4s has no text field yet, so "Add" makes a task with a number.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object Todo {

  enum Status derives Eq {
    case Open
    case Done
  }

  final case class Task(id: Int, title: String, status: Status) derives Eq

  /** Where the mouse is in the area at the bottom. */
  enum Pointer {
    case Outside
    case Inside(x: Int, y: Int)
  }

  /** @param nextId  the ID of the next task. An ID is never used again
    * @param pointed the task below the mouse
    * @param scrolls the number of scroll events over the list
    */
  final case class Model(tasks: List[Task], nextId: Int, pointed: Option[Int], pointer: Pointer, scrolls: Int)

  enum Msg {
    case Add
    case Toggle(id: Int)
    case MoveUp(id: Int)
    case Remove(id: Int)
    case Point(id: Int, event: HoverEvent)
    case PointerMoved(event: MouseMoveEvent)
    case PointerHovered(event: HoverEvent)
    case Scrolled
  }

  val initial: Model = {
    val count = 12
    Model((1 to count).toList.map(newTask), count + 1, none, Pointer.Outside, 0)
  }

  private def newTask(id: Int): Task = Task(id, s"Task ${id.show}", Status.Open)

  def update[F[*]](msg: Msg, model: Model): (Model, Cmd[F, Msg]) = (next(msg, model), Cmd.none)

  private def next(msg: Msg, model: Model): Model = msg match {
    case Msg.Add => model.copy(tasks = newTask(model.nextId) :: model.tasks, nextId = model.nextId + 1)
    case Msg.Toggle(id) =>
      model.copy(tasks = model.tasks.map(task => if (task.id === id) task.copy(status = other(task.status)) else task))
    case Msg.MoveUp(id) => model.copy(tasks = movedUp(id, model.tasks))
    case Msg.Remove(id) =>
      // The mouse does not leave a task that goes away.
      model.copy(tasks = model.tasks.filterNot(_.id === id), pointed = model.pointed.filterNot(_ === id))
    case Msg.Point(id, HoverEvent.Entered) => model.copy(pointed = id.some)
    // The mouse can enter the next task before it leaves this one.
    case Msg.Point(id, HoverEvent.Left) => model.copy(pointed = model.pointed.filterNot(_ === id))
    case Msg.PointerMoved(event) =>
      model.copy(pointer = Pointer.Inside(event.position.x.value.toInt, event.position.y.value.toInt))
    case Msg.PointerHovered(HoverEvent.Entered) => model
    case Msg.PointerHovered(HoverEvent.Left) => model.copy(pointer = Pointer.Outside)
    case Msg.Scrolled => model.copy(scrolls = model.scrolls + 1)
  }

  private def other(status: Status): Status = status match {
    case Status.Open => Status.Done
    case Status.Done => Status.Open
  }

  /** Puts the task before the one above it. The first task stays where it is. */
  private def movedUp(id: Int, tasks: List[Task]): List[Task] = {
    val (before, rest) = tasks.span(_.id =!= id)
    (before.lastOption, rest) match {
      case (Some(above), task :: after) => before.dropRight(1) ::: task :: above :: after
      case (None, _) | (_, Nil) => tasks
    }
  }

  def view(model: Model): Element[Msg] =
    div
      .flex
      .flexCol
      .gap(12.px)
      .p(20.px)
      .size(Fraction(1f))
      .bg(Color.rgb(0xf5f5f5))
      .textColor(Color.rgb(0x212121))
      .textSize(16.px)(
        div
          .flex
          .itemsCenter
          .justifyBetween(
            text(summary(model.tasks)),
            button("Add").withStyle(buttonStyle).hover(buttonHover).active(pressed).onClick(Msg.Add),
          ),
        div
          .flex
          .flexCol
          .gap(4.px)
          .h(300.px)
          .overflowYScroll
          .onScroll(_ => Msg.Scrolled)(model.tasks.map(task => memo(task)(row).key(task.id))*),
        text(s"Below the mouse: ${pointedTitle(model)}"),
        text(s"Scroll events: ${model.scrolls.show}"),
        div
          .h(60.px)
          .p(8.px)
          .bg(Color.rgb(0xe3f2fd))
          .cursor(CursorStyle.Crosshair)
          .onMouseMove(Msg.PointerMoved(_))
          .onHover(Msg.PointerHovered(_))(text(pointerText(model.pointer))),
      )

  /** It has a key, so a task that moves keeps its node and the mouse over it. */
  private def row(task: Task): Element[Msg] = {
    val (mark, look) = task.status match {
      case Status.Open => ("Done", Style.empty)
      case Status.Done => ("Open", Style.empty.opacity(Opacity(0.4f)))
    }
    div
      .flex
      .flexShrink(FlexFactor(0f))
      .itemsCenter
      .gap(8.px)
      .px(12.px)
      .py(6.px)
      .rounded(6.px)
      .bg(Color.rgb(0xffffff))
      .hover(Style.empty.bg(Color.rgb(0xfff3c4)))
      .onHover(Msg.Point(task.id, _))(
        div.flexGrow(FlexFactor(1f)).withStyle(look)(text(task.title)),
        rowButton(mark, Msg.Toggle(task.id)),
        rowButton("Up", Msg.MoveUp(task.id)),
        rowButton("Remove", Msg.Remove(task.id)),
      )
  }

  private def rowButton(label: String, msg: Msg): Element[Msg] =
    button(label)
      .cursorPointer
      .px(8.px)
      .rounded(4.px)
      .bg(Color.rgb(0xe0e0e0))
      .hover(Style.empty.bg(Color.rgb(0xbdbdbd)))
      .active(pressed)
      .onClick(msg)

  private def summary(tasks: List[Task]): String =
    s"${tasks.count(_.status === Status.Open).show} of ${tasks.length.show} open"

  private def pointedTitle(model: Model): String =
    model.pointed.flatMap(id => model.tasks.find(_.id === id)).fold("nothing")(_.title)

  private def pointerText(pointer: Pointer): String = pointer match {
    case Pointer.Outside => "Move the mouse here"
    case Pointer.Inside(x, y) => s"The mouse is at ${x.show}, ${y.show}"
  }

  private val buttonStyle: Style =
    Style
      .empty
      .cursorPointer
      .px(20.px)
      .py(6.px)
      .bg(Color.rgb(0x2e7d32))
      .textColor(Color.rgb(0xffffff))
      .rounded(6.px)

  private val buttonHover: Style = Style.empty.bg(Color.rgb(0x1b5e20))

  private val pressed: Style = Style.empty.opacity(Opacity(0.6f))

}
