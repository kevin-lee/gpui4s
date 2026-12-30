package todo

import cats.Id
import cats.syntax.all.*
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

/** Tests the pure functions of the example, with no window.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object TodoSpec extends Properties {

  override def tests: List[Test] = List(
    example("Add puts a task with the typed title at the top, and the text field is empty again", testAdd),
    example("Add does nothing when the title has only spaces", testAddNothing),
    example("Toggle, Up and Remove change only their task", testTask),
    property("random messages keep the IDs different, and the pointed task exists", testRandom),
    example("the pointed task changes with the mouse, in each order of the 2 events", testPoint),
    example("the pointer shows its position until the mouse leaves", testPointer),
    example("Up, Down and Remove give the focus to the task next to it", testFocus),
  )

  private def after(messages: Todo.Msg*): Todo.Model =
    messages.foldLeft(Todo.initial) { (model, msg) =>
      val (next, _) = Todo.update[Id](msg, model)
      next
    }

  private def ids(model: Todo.Model): List[Int] = model.tasks.map(_.id)

  private def moved(x: Int, y: Int): Todo.Msg =
    Todo.Msg.PointerMoved(MouseMoveEvent(gpui4s.core.Position(x.px, y.px), None, Set.empty))

  def testAdd: Result = {
    val model = after(Todo.Msg.ChangeDraft("Buy milk"), Todo.Msg.Add, Todo.Msg.ChangeDraft(" 우유 사기 "), Todo.Msg.Add)
    Result.all(
      List(
        ids(model) ==== 14 :: 13 :: (1 to 12).toList,
        model.tasks.take(2).map(_.title) ==== List("우유 사기", "Buy milk"),
        model.draft ==== "",
      )
    )
  }

  def testAddNothing: Result = {
    val model = after(Todo.Msg.ChangeDraft("  "), Todo.Msg.Add)
    Result.all(List(model.tasks ==== Todo.initial.tasks, model.draft ==== "  ", model.nextId ==== 13))
  }

  def testTask: Result = Result.all(
    List(
      after(Todo.Msg.Toggle(2)).tasks.filter(_.status === Todo.Status.Done).map(_.id) ==== List(2),
      after(Todo.Msg.Toggle(2), Todo.Msg.Toggle(2)).tasks ==== Todo.initial.tasks,
      ids(after(Todo.Msg.MoveUp(3))).take(4) ==== List(1, 3, 2, 4),
      ids(after(Todo.Msg.MoveUp(12))).drop(9) ==== List(10, 12, 11),
      after(Todo.Msg.MoveUp(1)).tasks ==== Todo.initial.tasks,
      after(Todo.Msg.MoveUp(99)).tasks ==== Todo.initial.tasks,
      ids(after(Todo.Msg.Remove(5))) ==== (1 to 12).toList.filterNot(_ === 5),
    )
  )

  /** The handles that `update` gives the focus to. */
  private def focused(model: Todo.Model, msg: Todo.Msg): List[FocusHandle] = {
    val (_, cmd) = Todo.update[Id](msg, model)
    cmd.actions.toList.collect { case Cmd.Action.Focus(handle) => handle }
  }

  def testFocus: Result = {
    val task                                    = FocusHandle.of[Int](_)
    val one                                     = Todo.initial.copy(tasks = Todo.initial.tasks.take(1))
    def first(msg: Todo.Msg): List[FocusHandle] = focused(Todo.initial, msg)
    Result.all(
      List(
        first(Todo.Msg.FocusBelow(1)) ==== List(task(2)),
        first(Todo.Msg.FocusBelow(12)) ==== List.empty,
        first(Todo.Msg.FocusAbove(2)) ==== List(task(1)),
        first(Todo.Msg.FocusAbove(1)) ==== List.empty,
        first(Todo.Msg.Remove(5)) ==== List(task(6)),
        first(Todo.Msg.Remove(12)) ==== List(task(11)),
        focused(one, Todo.Msg.Remove(1)) ==== List(Todo.addHandle),
        first(Todo.Msg.MoveUp(5)) ==== List.empty,
        first(Todo.Msg.Add) ==== List(Todo.draftHandle),
        first(Todo.Msg.ChangeDraft("a")) ==== List.empty,
      )
    )
  }

  private def genMsg: Gen[Todo.Msg] =
    for {
      id    <- Gen.int(Range.constant(1, 16))
      event <- Gen.element1(HoverEvent.Entered, HoverEvent.Left)
      msg   <- Gen.element1(
                 Todo.Msg.ChangeDraft(s"Title ${id.show}"),
                 Todo.Msg.Add,
                 Todo.Msg.Toggle(id),
                 Todo.Msg.MoveUp(id),
                 Todo.Msg.Remove(id),
                 Todo.Msg.Point(id, event),
               )
    } yield msg

  def testRandom: Property =
    for {
      messages <- Gen.list(genMsg, Range.linear(0, 40)).log("messages")
    } yield {
      // A window sends events only for the tasks that it shows.
      val model = messages.foldLeft(Todo.initial) {
        case (model, Todo.Msg.Point(id, _)) if !ids(model).contains(id) => model
        case (model, msg) =>
          val (next, _) = Todo.update[Id](msg, model)
          next
      }
      Result.all(
        List(
          ids(model).distinct ==== ids(model),
          Result.assert(model.pointed.forall(ids(model).contains)).log("the pointed task"),
          Result.assert(ids(model).forall(_ < model.nextId)).log("the next ID"),
        )
      )
    }

  def testPoint: Result = {
    val entered = Todo.Msg.Point(1, HoverEvent.Entered)
    val left    = Todo.Msg.Point(1, HoverEvent.Left)
    val next    = Todo.Msg.Point(2, HoverEvent.Entered)
    Result.all(
      List(
        after(entered).pointed ==== Some(1),
        after(entered, left).pointed ==== None,
        after(entered, left, next).pointed ==== Some(2),
        after(entered, next, left).pointed ==== Some(2),
        after(entered, Todo.Msg.Remove(1)).pointed ==== None,
        after(entered, Todo.Msg.Remove(2)).pointed ==== Some(1),
      )
    )
  }

  def testPointer: Result = Result.all(
    List(
      after(moved(3, 4)).pointer ==== Todo.Pointer.Inside(3, 4),
      after(moved(3, 4), Todo.Msg.PointerHovered(HoverEvent.Entered)).pointer ==== Todo.Pointer.Inside(3, 4),
      after(moved(3, 4), Todo.Msg.PointerHovered(HoverEvent.Left)).pointer ==== Todo.Pointer.Outside,
      after(Todo.Msg.Scrolled, Todo.Msg.Scrolled).scrolls ==== 2,
    )
  )

}
