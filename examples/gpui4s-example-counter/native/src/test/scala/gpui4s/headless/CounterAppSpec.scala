package gpui4s.headless

import counter.CounterApp
import hedgehog.*
import hedgehog.runner.*

/** Runs the counter end to end with the Rust shim, in a GPUI test window that needs no display.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object CounterAppSpec extends Properties {

  override def tests: List[Test] = List(
    example("a click on a button changes the text in the window", testClicks),
    example("the app ends after the window closed", testClose),
  )

  def testClicks: Result = HeadlessApp.run(CounterApp) { app =>
    val first  = app.drawnTexts
    val plus   = app.click("+")
    val second = app.drawnTexts
    val more   = List.fill(3)(app.click("-"))
    Result.all(
      List(
        app.started ==== Right(()),
        app.title ==== "Counter",
        first ==== List("Count: 0", "-", "+"),
        plus ==== Right(()),
        second ==== List("Count: 1", "-", "+"),
        more ==== List.fill(3)(Right(())),
        app.drawnTexts ==== List("Count: -2", "-", "+"),
      )
    )
  }

  def testClose: Result = HeadlessApp.run(CounterApp) { app =>
    val before = app.hasEnded
    val closed = app.closeWindow()
    Result.all(List(before ==== false, closed ==== Right(()), app.hasEnded ==== true))
  }

}
