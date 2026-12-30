package gpui4s.headless

import cats.syntax.all.*
import gpui4s.protocol.NodeId
import gpui4s.runtime.BackendError
import hedgehog.*
import hedgehog.runner.*
import people.PeopleApp

/** Runs the example end to end with the Rust shim, in a GPUI test window that needs no display.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object PeopleAppSpec extends Properties {

  override def tests: List[Test] = List(
    example("the list shows each place of 100000 people, and has only the rows near the view", testScroll),
    example("the key bindings search, end the search and add a person", testKeys),
    example("Command+D removes the person of the note with the focus, and nothing without one", testRemove),
    example("a note keeps its text, its cursor and undo while its row is far away", testNote),
  )

  private def scroll(app: HeadlessApp, y: Float): Either[BackendError, Unit] =
    app.virtualLists.headOption.toRight(BackendError.InvalidArgument).flatMap(app.scrollNode(_, y))

  /** The names in the window, from the top down. */
  private def names(app: HeadlessApp): List[String] = app.drawnTexts.filter(_.lastOption.exists(_.isDigit))

  private def has(app: HeadlessApp, text: String): Result =
    Result.assert(app.drawnTexts.contains(text)).log(app.drawnTexts.toString)

  /** The text field in the row of this person. */
  private def note(app: HeadlessApp, name: String): Option[NodeId] =
    app.nodeOf(name).flatMap(app.parentOf).flatMap(app.childOf(_, 1))

  private def noteText(app: HeadlessApp, name: String): Option[(String, Int)] =
    note(app, name).flatMap(app.fieldOf).map(field => (field.text, field.head))

  def testScroll: Result = HeadlessApp.run(PeopleApp) { app =>
    val first = names(app).headOption
    val down  = scroll(app, -40f * 50000)
    val top   = names(app).headOption
    val rows  = app.virtualLists.map(app.rowNodes(_).length)
    Result.all(
      List(
        app.started ==== Right(()),
        down ==== Right(()),
        has(app, "100000 of 100000 people"),
        first ==== Some("Ada Kim 1"),
        top.map(_.split(' ').lastOption) ==== Some(Some("50001")),
        // The view shows about 12 rows, and there are 10 more on each side.
        Result.assert(rows.forall(count => count > 20 && count < 40)).log(rows.toString),
        app.treesAgree ==== true,
      )
    )
  }

  def testKeys: Result = HeadlessApp.run(PeopleApp) { app =>
    // The result of a search starts at the top, also after a scroll.
    val down   = scroll(app, -40f * 50000)
    val search = app.key("cmd-f").flatMap(_ => app.typeText("하늘 park 21"))
    // The first text is the one of the search field.
    val found  = names(app).drop(1)
    val clear  = app.key("escape")
    val all    = names(app).headOption
    val add    = app.key("cmd-enter")
    Result.all(
      List(
        List(down, search, clear, add).sequence_ ==== Right(()),
        Result
          .assert(
            found.headOption.contains("하늘 Park 21") && found
              .forall(name => name.startsWith("하늘 Park ") && name.contains("21"))
          )
          .log(found.toString),
        all ==== Some("Ada Kim 1"),
        app.field("Search").map(_.text) ==== Some(""),
        names(app).headOption ==== Some("New person 100001"),
        has(app, "100001 of 100001 people"),
      )
    )
  }

  def testRemove: Result = HeadlessApp.run(PeopleApp) { app =>
    val nothing = app.key("cmd-f").flatMap(_ => app.key("cmd-d"))
    val before  = has(app, "100000 of 100000 people")
    // Tab goes from the search field to the notes.
    val remove  = List("tab", "tab", "cmd-d").traverse_(app.key(_))
    Result.all(
      List(
        List(nothing, remove).sequence_ ==== Right(()),
        before,
        has(app, "99999 of 99999 people"),
        names(app).take(2) ==== List("Ada Kim 1", "하늘 Kim 3"),
        app.focused ==== app.fieldNode("Search"),
        app.treesAgree ==== true,
      )
    )
  }

  def testNote: Result = HeadlessApp.run(PeopleApp) { app =>
    val typed =
      List("cmd-f", "tab").traverse_(app.key(_)).flatMap(_ => app.typeText("ab")).flatMap(_ => app.key("left"))
    val node  = note(app, "Ada Kim 1")
    // The search field takes the focus, so only the use of the note keeps its row.
    val away  = app.key("cmd-f").flatMap(_ => scroll(app, -40f * 30000))
    val gone  = app.bounds("Ada Kim 1").map(_.y)
    val back  = scroll(app, 40f * 30000)
    val shown = noteText(app, "Ada Kim 1")
    val undo  = app.key("tab").flatMap(_ => app.key("cmd-z"))
    Result.all(
      List(
        List(typed, away, back, undo).sequence_ ==== Right(()),
        Result.assert(gone.forall(_ < 0f)),
        Result.assert(node.isDefined),
        note(app, "Ada Kim 1") ==== node,
        shown ==== Some(("ab", 1)),
        noteText(app, "Ada Kim 1").map { case (text, _) => text } ==== Some(""),
      )
    )
  }

}
