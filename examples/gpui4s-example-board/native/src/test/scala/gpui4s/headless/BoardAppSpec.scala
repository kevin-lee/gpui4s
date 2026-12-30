package gpui4s.headless

import board.BoardApp
import cats.syntax.all.*
import gpui4s.runtime.BackendError
import hedgehog.*
import hedgehog.runner.*

/** Runs the example end to end with the Rust shim, in a GPUI test window that needs no display.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object BoardAppSpec extends Properties {

  override def tests: List[Test] = List(
    example("a card goes to the column of the drop, and the chart counts it there", testDrag),
    example("a drop on the upper half of a card goes before it", testOrder),
    example("the menu moves a card with the keyboard only, and its button has the focus again", testKeyboard),
    example("Enter adds a card with Korean text, and the first Enter only finishes marked text", testAdd),
    example("the tooltip of a card shows after a time", testTooltip),
  )

  private val ready: Either[BackendError, Unit] = ().asRight

  /** The middle of the element that has this text directly in it. */
  private def placeOf(app: HeadlessApp, label: String): Either[BackendError, (Float, Float)] =
    app
      .bounds(label)
      .map(bounds => (bounds.x + bounds.width / 2f, bounds.y + bounds.height / 2f))
      .toRight(BackendError.InvalidArgument)

  /** Drags the card with this title, and lets it go `down` pixels below the middle of the element with the text `target`. */
  private def drag(app: HeadlessApp, title: String, target: String, down: Float): Either[BackendError, Unit] =
    for {
      from <- placeOf(app, title)
      to   <- placeOf(app, target)
      (fromX, fromY) = from
      (toX, toY)     = to
      _ <- app.pressAt(fromX, fromY)
      _ <- app.dragTo(fromX + 10f, fromY)
      _ <- app.dragTo(toX, toY + down)
      _ <- app.releaseAt(toX, toY + down)
    } yield ()

  private def headers(app: HeadlessApp): List[String] = app.drawnTexts.filter(_.endsWith(")"))

  /** The titles of the cards, column by column. */
  private def titles(app: HeadlessApp): List[String] = {
    val known = Set("Write the text", "그림 그리기", "Ask for a review", "Fix the title", "Choose a name", "새 카드")
    app.drawnTexts.filter(known.contains)
  }

  def testDrag: Result = HeadlessApp.run(BoardApp) { app =>
    val before = headers(app)
    val moved  = drag(app, "Write the text", "Done (1)", 100f)
    Result.all(
      List(
        app.started ==== ready,
        before ==== List("To do (3)", "Doing (1)", "Done (1)"),
        moved ==== ready,
        headers(app) ==== List("To do (2)", "Doing (1)", "Done (2)"),
        titles(app) ==== List("그림 그리기", "Ask for a review", "Fix the title", "Choose a name", "Write the text"),
        // The numbers of the chart.
        app.drawnTexts.filter(_.forall(_.isDigit)) ==== List("2", "1", "2"),
        app.treesAgree ==== true,
      )
    )
  }

  def testOrder: Result = HeadlessApp.run(BoardApp) { app =>
    val first  = drag(app, "Ask for a review", "Write the text", -8f)
    val order  = titles(app).take(3)
    val second = drag(app, "Ask for a review", "Write the text", 8f)
    Result.all(
      List(
        (first, second) ==== ((ready, ready)),
        order ==== List("Ask for a review", "Write the text", "그림 그리기"),
        titles(app).take(3) ==== List("Write the text", "Ask for a review", "그림 그리기"),
      )
    )
  }

  def testKeyboard: Result = HeadlessApp.run(BoardApp) { app =>
    // The field, "Add" and the menu button of the first card.
    val open    = List("tab", "tab", "tab", "enter").traverse_(app.key(_))
    val item    = app.focusedLabel
    val pick    = List("down", "enter").traverse_(app.key(_))
    val columns = headers(app)
    // Enter opens the menu of the same card, which is in the last column now.
    val again   = app.key("enter")
    val items   = app.drawnTexts.filter(_.startsWith("Move to"))
    val close   = app.key("escape")
    Result.all(
      List(
        List(open, pick, again, close).sequence_ ==== ready,
        item ==== Some("Move to Doing"),
        columns ==== List("To do (2)", "Doing (1)", "Done (2)"),
        items ==== List("Move to To do", "Move to Doing"),
        app.drawnTexts.filter(_.startsWith("Move to")) ==== List.empty,
        app.focusedLabel ==== Some("Menu"),
        app.treesAgree ==== true,
      )
    )
  }

  def testAdd: Result = HeadlessApp.run(BoardApp) { app =>
    val marked   = List(app.key("tab"), app.compose("새 카드")).sequence_
    val finished = app.commit("새 카드")
    val before   = headers(app).headOption
    val added    = app.key("enter")
    Result.all(
      List(
        List(marked, finished, added).sequence_ ==== ready,
        before ==== Some("To do (3)"),
        headers(app).headOption ==== Some("To do (4)"),
        Result.assert(titles(app).contains("새 카드")),
        app.field("New card").map(_.text) ==== Some(""),
      )
    )
  }

  def testTooltip: Result = HeadlessApp.run(BoardApp) { app =>
    val tip   = "Card 1: drag it, or use its menu"
    val early = app.moveOver("Write the text").map(_ => app.drawnTexts.contains(tip))
    val late  = app.advance(600).map(_ => app.drawnTexts.contains(tip))
    Result.all(List(early ==== false.asRight, late ==== true.asRight))
  }

}
