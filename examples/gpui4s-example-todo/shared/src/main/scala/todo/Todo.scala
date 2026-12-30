package todo

import cats.Eq
import cats.derived.*
import cats.syntax.all.*
import gpui4s.core.FlexFactor
import gpui4s.ui.*

/** A list of tasks that scrolls. It shows a text field, the styles for the mouse, the scroll offset, the mouse events,
  * the keys, the focus, a picture and icons.
  *
  * It also works with the keyboard only:
  *
  *   - Tab and Shift+Tab go through the text field, "Add", the tasks and their buttons, and Enter or Space clicks a
  *     button.
  *   - Enter in the text field adds the task, as "Add" does. Then the field is empty and has the focus, for the next
  *     title.
  *   - Up and Down go to the task above and below.
  *   - Delete or Backspace removes the task, and the next task gets the focus.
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

  /** @param draft   the title in the text field
    * @param nextId  the ID of the next task. An ID is never used again
    * @param pointed the task below the mouse
    * @param scrolls the number of scroll events over the list
    */
  final case class Model(
    draft: String,
    tasks: List[Task],
    nextId: Int,
    pointed: Option[Int],
    pointer: Pointer,
    scrolls: Int,
  )

  enum Msg {
    case ChangeDraft(text: String)

    /** Add a task with the title in the text field. A title with only spaces adds nothing. */
    case Add
    case Toggle(id: Int)
    case MoveUp(id: Int)
    case Remove(id: Int)

    /** Give the focus to the task above or below this one. */
    case FocusAbove(id: Int)
    case FocusBelow(id: Int)
    case Point(id: Int, event: HoverEvent)
    case PointerMoved(event: MouseMoveEvent)
    case PointerHovered(event: HoverEvent)
    case Scrolled
  }

  val initial: Model = {
    val count = 12
    Model("", (1 to count).toList.map(id => newTask(id, s"Task ${id.show}")), count + 1, none, Pointer.Outside, 0)
  }

  private def newTask(id: Int, title: String): Task = Task(id, title, Status.Open)

  def update[F[*]](msg: Msg, model: Model): (Model, Cmd[F, Msg]) =
    (next(msg, model), nextFocus(msg, model).fold(Cmd.none)(Cmd.focus(_)))

  /** The element that gets the focus. `None` means that the focus stays where it is. */
  private def nextFocus(msg: Msg, model: Model): Option[FocusHandle] = {
    def around(id: Int): (Option[Task], Option[Task]) = {
      val (before, rest) = model.tasks.span(_.id =!= id)
      (before.lastOption, rest.drop(1).headOption)
    }
    msg match {
      case Msg.Remove(id) =>
        // Without it, the focus is gone with the task, and Tab starts again at the first element.
        val (above, below) = around(id)
        below.orElse(above).map(handleOf).getOrElse(addHandle).some
      case Msg.FocusAbove(id) =>
        val (above, _) = around(id)
        above.map(handleOf)
      case Msg.FocusBelow(id) =>
        val (_, below) = around(id)
        below.map(handleOf)
      case Msg.Add => draftHandle.some
      case Msg.ChangeDraft(_) | Msg.Toggle(_) | Msg.MoveUp(_) | Msg.Point(_, _) | Msg.PointerMoved(_) |
           Msg.PointerHovered(_) | Msg.Scrolled =>
        none
    }
  }

  private[todo] val draftHandle: FocusHandle = FocusHandle(Key("draft"))

  private[todo] val addHandle: FocusHandle = FocusHandle(Key("add"))

  private[todo] def handleOf(task: Task): FocusHandle = FocusHandle.of(task.id)

  private def next(msg: Msg, model: Model): Model = msg match {
    case Msg.ChangeDraft(text) => model.copy(draft = text)
    case Msg.Add =>
      val title = model.draft.trim
      if (title.isEmpty)
        model
      else
        model.copy(draft = "", tasks = newTask(model.nextId, title) :: model.tasks, nextId = model.nextId + 1)
    case Msg.Toggle(id) =>
      model.copy(tasks = model.tasks.map(task => if (task.id === id) task.copy(status = other(task.status)) else task))
    case Msg.MoveUp(id) => model.copy(tasks = movedUp(id, model.tasks))
    case Msg.Remove(id) =>
      // The mouse does not leave a task that goes away.
      model.copy(tasks = model.tasks.filterNot(_.id === id), pointed = model.pointed.filterNot(_ === id))
    case Msg.Point(id, HoverEvent.Entered) => model.copy(pointed = id.some)
    case Msg.FocusAbove(_) | Msg.FocusBelow(_) => model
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
          .gap(12.px)(
            div.flex.itemsCenter.gap(10.px)(img(Pictures.logo).size(32.px), text(summary(model.tasks))),
            draftField(model.draft),
            button("Add")
              .withStyle(buttonStyle)
              .hover(buttonHover)
              .active(pressed)
              .trackFocus(addHandle)
              .tabIndex(0)
              .focusVisible(focusBorder)
              .onClick(Msg.Add),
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

  /** The Input Method Editor (IME) uses Enter too. The app gets the key only when the IME is done. */
  private def draftField(draft: String): Element[Msg] =
    textField(draft)
      .placeholder("New task")
      .flexGrow(FlexFactor(1f))
      .px(8.px)
      .py(6.px)
      .bg(Color.rgb(0xffffff))
      .rounded(6.px)
      .border(2.px)
      .borderColor(Color.rgb(0xbdbdbd))
      .trackFocus(draftHandle)
      .focus(focusBorder)
      .onTextChanged(Msg.ChangeDraft(_))
      .onKeyDown(KeyName.Enter, Msg.Add)

  /** It has a key, so a task that moves keeps its node and the mouse over it. */
  private def row(task: Task): Element[Msg] = {
    val (mark, icon, look) = task.status match {
      case Status.Open => ("Done", Pictures.check, Style.empty)
      case Status.Done => ("Open", Pictures.circle, Style.empty.opacity(Opacity(0.4f)))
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
      .border(2.px)
      .borderColor(Color.rgba(0x00000000))
      .hover(Style.empty.bg(Color.rgb(0xfff3c4)))
      .trackFocus(handleOf(task))
      .tabIndex(0)
      .focusVisible(focusBorder)
      .onKeyDownWith(rowKey(task.id, _))
      .onHover(Msg.Point(task.id, _))(
        div.flexGrow(FlexFactor(1f)).withStyle(look)(text(task.title)),
        rowButton(mark, icon, Msg.Toggle(task.id)),
        rowButton("Up", Pictures.up, Msg.MoveUp(task.id)),
        rowButton("Remove", Pictures.cross, Msg.Remove(task.id)),
      )
  }

  /** The buttons of the task are inside it, so the keys also work while one of them has the focus. */
  private def rowKey(id: Int, event: KeyDownEvent): Option[Msg] =
    if (event.keystroke.modifiers.isEmpty) {
      event.keystroke.key match {
        case KeyName.Up => Msg.FocusAbove(id).some
        case KeyName.Down => Msg.FocusBelow(id).some
        case KeyName.Delete | KeyName.Backspace =>
          event.press match {
            case KeyPress.New => Msg.Remove(id).some
            // A key that a person holds down too long must not remove more tasks.
            case KeyPress.Held => none
          }
        case _ => none
      }
    } else {
      none
    }

  /** The icon has the text color of the button, also while the mouse is over it. */
  private def rowButton(label: String, icon: ImageBytes, msg: Msg): Element[Msg] =
    div
      .flex
      .itemsCenter
      .gap(4.px)
      .cursorPointer
      .px(8.px)
      .rounded(4.px)
      .border(2.px)
      .borderColor(Color.rgba(0x00000000))
      .bg(Color.rgb(0xe0e0e0))
      .tabIndex(0)
      .focusVisible(focusBorder)
      .hover(Style.empty.bg(Color.rgb(0xbdbdbd)).textColor(Color.rgb(0x1565c0)))
      .active(pressed)
      .onClick(msg)(svg(icon).size(14.px), text(label))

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
      .border(2.px)
      .borderColor(Color.rgba(0x00000000))

  private val buttonHover: Style = Style.empty.bg(Color.rgb(0x1b5e20))

  /** It shows where the keyboard is, and a click with the mouse does not show it. */
  private val focusBorder: Style = Style.empty.borderColor(Color.rgb(0x1565c0))

  private val pressed: Style = Style.empty.opacity(Opacity(0.6f))

}
