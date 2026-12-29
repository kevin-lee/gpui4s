package gpui4s.headless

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
    example("the window reacts while the work runs, and then it shows the failure", testFail)
  )

  private def texts(status: String, clicks: Int): List[String] =
    List(status, "Load", "Load and fail", "Click", s"Clicks: ${clicks.toString}")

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
