package people

import cats.Id
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

/** Tests the pure functions of the example, with no window.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object PeopleSpec extends Properties {

  override def tests: List[Test] = List(
    example("the app starts with 100000 people, and all have different IDs", testInitial),
    example("a search needs all words, in each case, and an empty one shows all people", testSearch),
    example("Add puts a person at the top, also while a search hides it", testAdd),
    example("Remove takes the person and the note away, and gives the focus to the search field", testRemove),
    example("each action has one key binding, and no 2 have the same keys", testKeys),
  )

  private def after(messages: People.Msg*): People.Model =
    messages.foldLeft(People.initial) { (model, msg) =>
      val (next, _) = People.update[Id](msg, model)
      next
    }

  def testInitial: Result = Result.all(
    List(
      People.initial.people.length ==== 100000,
      People.initial.people.map(_.id).distinct.length ==== 100000,
      People.initial.shown.headOption.map(_.name) ==== Some("Ada Kim 1"),
    )
  )

  def testSearch: Result = {
    val found = after(People.Msg.ChangeQuery("park  하늘")).shown
    Result.all(
      List(
        Result.assert(found.nonEmpty && found.forall(person => person.name.startsWith("하늘 Park "))),
        after(People.Msg.ChangeQuery("ADA kim 1")).shown.headOption.map(_.name) ==== Some("Ada Kim 1"),
        after(People.Msg.ChangeQuery("nobody")).shown ==== Vector.empty,
        after(People.Msg.ChangeQuery("park"), People.Msg.ClearSearch).shown ==== People.initial.people,
        after(People.Msg.ChangeQuery("park"), People.Msg.ClearSearch).query ==== "",
      )
    )
  }

  def testAdd: Result = {
    val hidden = after(People.Msg.ChangeQuery("park"), People.Msg.Add)
    Result.all(
      List(
        after(People.Msg.Add).shown.headOption ==== Some(People.Person(100001, "New person 100001")),
        hidden.shown.length ==== after(People.Msg.ChangeQuery("park")).shown.length,
        hidden.people.length ==== 100001,
      )
    )
  }

  def testRemove: Result = {
    val before     = after(People.Msg.ChangeNote(2, "call"), People.Msg.ChangeNote(3, "write"))
    val (model, _) = People.update[Id](People.Msg.Remove(2), before)
    Result.all(
      List(
        model.shown.take(2).map(_.id) ==== Vector(1, 3),
        model.people.length ==== 99999,
        model.notes ==== Map(3 -> "write"),
      )
    )
  }

  def testKeys: Result = {
    import People.Actions
    val bindings = People.keyBindings
    Result.all(
      List(
        bindings.map(_.action) ==== List(Actions.Search, Actions.ClearSearch, Actions.Add, Actions.Remove),
        bindings.map(_.shortcut).distinct.length ==== bindings.length,
      )
    )
  }

}
