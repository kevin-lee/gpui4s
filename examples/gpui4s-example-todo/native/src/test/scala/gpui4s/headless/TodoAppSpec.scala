package gpui4s.headless

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*
import todo.TodoApp

/** Runs the example end to end with the Rust shim, in a GPUI test window that needs no display.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object TodoAppSpec extends Properties {

  override def tests: List[Test] = List(
    example("the list keeps its scroll offset when a task goes away and a new one comes", testScroll),
    example("the window shows the task below the mouse and the position of the mouse", testMouse),
  )

  def testScroll: Result = HeadlessApp.run(TodoApp) { app =>
    def top(label: String): Option[Float] = app.bounds(label).map(_.y)
    val first                             = top("Task 1")
    val scroll                            = app.scroll("Task 2", -60f)
    val scrolled                          = top("Task 1")
    val frame                             = app.nextFrame()
    val before                            = top("Task 5")
    val add                               = app.click("Add")
    val shown                             = top("Task 13")
    Result.all(
      List(
        app.started ==== Right(()),
        List(scroll, frame, add).sequence_ ==== Right(()),
        scrolled ==== first.map(_ - 60f),
        // The new task takes the place of the first one, which is above the visible part.
        shown ==== scrolled,
        Result.assert((top("Task 5"), before).mapN(_ > _).contains(true)).log("the rows below the new one move down"),
        Result.assert(app.drawnTexts.contains("Scroll events: 1")).log(app.drawnTexts.toString),
        Result.assert(app.drawnTexts.contains("13 of 13 open")).log(app.drawnTexts.toString),
      )
    )
  }

  def testMouse: Result = HeadlessApp.run(TodoApp) { app =>
    val over    = app.moveOver("Task 3")
    val pointed = app.drawnTexts
    val area    = app.moveOver("Move the mouse here")
    val _       = app.nextFrame()
    val inside  = app.drawnTexts
    val back    = app.moveOver("Task 1")
    Result.all(
      List(
        List(over, area, back).sequence_ ==== Right(()),
        Result.assert(pointed.contains("Below the mouse: Task 3")).log(pointed.toString),
        Result.assert(inside.contains("Below the mouse: nothing")).log(inside.toString),
        Result.assert(inside.exists(_.startsWith("The mouse is at "))).log(inside.toString),
        Result.assert(app.drawnTexts.contains("Move the mouse here")).log(app.drawnTexts.toString),
        Result.assert(app.drawnTexts.contains("Below the mouse: Task 1")).log(app.drawnTexts.toString),
      )
    )
  }

}
