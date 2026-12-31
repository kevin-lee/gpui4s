package notes

import cats.Id
import cats.syntax.all.*
import gpui4s.core.WindowTarget
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*
import notes.Notes.{Model, Msg, Panel, Progress}

/** The functions of the example with no window.
  *
  * @author Kevin Lee
  * @since 2027-01-01
  */
object NotesSpec extends Properties {

  override def tests: List[Test] = List(
    property("each open note has 1 window, and no window has a removed note", testWindows),
    example("a note that is open already comes to the front", testOpenAgain),
    example("a close asks only when the text is not saved", testClose),
    example("the title of a window is the text while a person types", testTitle),
  )

  private def after(model: Model, msgs: Msg*): Model = msgs.foldLeft(model) { (model, msg) =>
    val (next, _) = Notes.update[Id](msg, model)
    next
  }

  private val genMsg: Gen[Msg] = {
    val note = Gen.int(Range.linear(1, 6))
    Gen.choice1(
      Gen.constant(Msg.Add),
      note.map(Msg.Open(_)),
      note.map(Msg.Edit(_, "text")),
      note.map(Msg.Save(_)),
      note.map(Msg.Close(_)),
      note.map(Msg.SaveAndClose(_)),
      note.map(Msg.Discard(_)),
      note.map(Msg.Toggle(_)),
      note.map(Msg.Remove(_)),
    )
  }

  def testWindows: Property =
    for {
      msgs <- genMsg.list(Range.linear(0, 40)).log("msgs")
    } yield {
      val model = after(Notes.initial, msgs*)
      val open  = model.editors.map(_.note)
      Result.all(
        List(
          Notes.windows(model).map(_.key) ==== open.map(id => Key.Number(id.toLong)),
          open.distinct ==== open,
          open.filterNot(id => model.notes.exists(_.id === id)) ==== List.empty,
        )
      )
    }

  def testOpenAgain: Result = {
    val model        = after(Notes.initial, Msg.Open(2))
    val (again, cmd) = Notes.update[Id](Msg.Open(2), model)
    val fronts       = cmd.actions.toList.collect { case Cmd.Action.BringToFront(window) => window }
    Result.all(List(again ==== model, fronts ==== List(WindowTarget.Extra(Key.Number(2L)))))
  }

  def testClose: Result = {
    val typed                             = after(Notes.initial, Msg.Open(1), Msg.Edit(1, "new"))
    val asked                             = after(typed, Msg.Close(1))
    def texts(model: Model): List[String] = model.notes.take(1).map(_.text)
    Result.all(
      List(
        after(Notes.initial, Msg.Open(1), Msg.Close(1)) ==== Notes.initial,
        asked.editors.map(_.panel) ==== List(Panel.AskToSave),
        texts(asked) ==== List("Buy milk"),
        after(typed, Msg.Save(1), Msg.Close(1)).editors ==== List.empty,
        after(asked, Msg.SaveAndClose(1)).editors ==== List.empty,
        texts(after(asked, Msg.SaveAndClose(1))) ==== List("new"),
        texts(after(asked, Msg.Discard(1))) ==== List("Buy milk"),
        after(asked, Msg.ShowPanel(1, Panel.Closed)) ==== typed,
        after(asked, Msg.Toggle(1)).notes.take(1).map(_.progress) ==== List(Progress.Done),
      )
    )
  }

  def testTitle: Result = {
    val titles = List("한글", "").map { text =>
      Notes.windows(after(Notes.initial, Msg.Open(1), Msg.Edit(1, text))).map(_.options.title)
    }
    titles ==== List(List("한글"), List("New note"))
  }

}
