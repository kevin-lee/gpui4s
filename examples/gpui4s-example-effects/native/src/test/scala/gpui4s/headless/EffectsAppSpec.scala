package gpui4s.headless

import cats.syntax.all.*
import effects.EffectsApp
import hedgehog.*
import hedgehog.runner.*

/** Runs the example end to end with the Rust shim, in a GPUI test window that needs no display.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object EffectsAppSpec extends Properties {

  override def tests: List[Test] = List(
    example("the window reacts while the work runs, and then it shows the failure", testFail),
    example("a close while Save runs shows the question, and Quit Now ends the app", testClose("the close button")),
    example("the button Quit shows the question too", testClose("Quit")),
  )

  private def texts(status: String, clicks: Int): List[String] =
    List(
      status,
      "Load",
      "Load and fail",
      "Click",
      "Not saved",
      "Save",
      "Save and fail",
      "Quit",
      s"Clicks: ${clicks.toString}",
    )

  /** The work of "Save" needs 10 seconds, and this test does not wait for it. */
  private def testClose(way: String): Result = HeadlessApp.run(EffectsApp) { app =>
    val save     = app.click("Save")
    val _        = if (way === "Quit") app.click("Quit") else app.closeWindow()
    val question = app.question
    val open     = app.hasEnded
    val answer   = app.answer("Quit Now")
    Result.all(
      List(
        save ==== Right(()),
        question ==== Some("Work is still in progress"),
        open ==== false,
        answer ==== Right(()),
        app.hasEnded ==== true,
      )
    )
  }

  def testFail: Result = HeadlessApp.run(EffectsApp) { app =>
    val first   = app.drawnTexts
    val load    = app.click("Load and fail")
    val loading = app.drawnTexts
    val click   = app.click("Click")
    val clicked = app.drawnTexts
    val failed  = app.awaitTexts(texts("Failed: no connection", 1))
    Result.all(
      List(
        app.started ==== Right(()),
        first ==== texts("Nothing loaded", 0),
        load ==== Right(()),
        loading ==== texts("Loading", 0),
        click ==== Right(()),
        clicked ==== texts("Loading", 1),
        Result.assert(failed).log(s"the window shows ${app.drawnTexts.toString}"),
      )
    )
  }

}
