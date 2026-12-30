package gpui4s.headless

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*
import gpui4s.core.{ImageFormat, ImageSource}
import todo.{Pictures, TodoApp}

/** Runs the example end to end with the Rust shim, in a GPUI test window that needs no display.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object TodoAppSpec extends Properties {

  override def tests: List[Test] = List(
    example("the list keeps its scroll offset when a task goes away and a new one comes", testScroll),
    example("the window shows the task below the mouse and the position of the mouse", testMouse),
    example("the app works with the keyboard only", testKeyboard),
    example("a person types a title, and Enter or Add makes the task and empties the field", testTitle),
    example("a title of single Korean letters stays as typed, with Enter and with Add", testLetters),
    example("the window shows the picture and the icons, and each image is there one time", testImages),
  )

  def testScroll: Result = HeadlessApp.run(TodoApp) { app =>
    def top(label: String): Option[Float] = app.bounds(label).map(_.y)
    val first                             = top("Task 1")
    val scroll                            = app.scroll("Task 2", -60f)
    val scrolled                          = top("Task 1")
    val frame                             = app.nextFrame()
    val before                            = top("Task 5")
    val field                             = app.fieldNode("New task").traverse_(app.clickNode(_))
    val add                               = app.typeText("Buy milk").flatMap(_ => app.click("Add"))
    val shown                             = top("Buy milk")
    Result.all(
      List(
        app.started ==== Right(()),
        List(scroll, frame, field, add).sequence_ ==== Right(()),
        scrolled ==== first.map(_ - 60f),
        // The new task takes the place of the first one, which is above the visible part.
        shown ==== scrolled,
        Result.assert((top("Task 5"), before).mapN(_ > _).contains(true)).log("the rows below the new one move down"),
        Result.assert(app.drawnTexts.contains("Scroll events: 1")).log(app.drawnTexts.toString),
        Result.assert(app.drawnTexts.contains("13 of 13 open")).log(app.drawnTexts.toString),
      )
    )
  }

  /** No step uses the mouse. */
  def testKeyboard: Result = HeadlessApp.run(TodoApp) { app =>
    def after(keys: String*): Either[gpui4s.runtime.BackendError, Option[String]] =
      keys.toList.traverse_(app.key(_)).map(_ => app.focusedLabel)
    def isVisible(label: String): Result                                          = {
      val list = app.nodeOf(label).flatMap(app.parentOf).flatMap(app.parentOf)
      Result
        .assert(list.isDefined && app.bounds(label).exists(row => row.y >= 50f && row.y + row.height <= 370f))
        .log(label)
    }
    Result.all(
      List(
        app.key("tab").flatMap(_ => app.typeText("Buy milk")).flatMap(_ => app.key("enter")) ==== Right(()),
        app.focused ==== app.fieldNode("New task"),
        Result.assert(app.drawnTexts.contains("13 of 13 open")).log(app.drawnTexts.toString),
        after("tab") ==== Right(Some("Add")),
        after("tab") ==== Right(Some("Buy milk")),
        after("down", "down") ==== Right(Some("Task 2")),
        // "Done", "Up" and "Remove" are the buttons of the task.
        after("tab", "space") ==== Right(Some("Open")),
        Result.assert(app.drawnTexts.contains("12 of 13 open")).log(app.drawnTexts.toString),
        after("tab", "enter") ==== Right(Some("Up")),
        after("tab", "enter") ==== Right(Some("Task 1")),
        after("delete") ==== Right(Some("Task 3")),
        Result.assert(app.drawnTexts.contains("11 of 11 open")).log(app.drawnTexts.toString),
        after(List.fill(8)("down")*) ==== Right(Some("Task 11")),
        isVisible("Task 11"),
        after("down", "down", "backspace") ==== Right(Some("Task 11")),
        after(List.fill(12)("up")*) ==== Right(Some("Buy milk")),
        isVisible("Buy milk"),
        app.treesAgree ==== true,
      )
    )
  }

  def testTitle: Result = HeadlessApp.run(TodoApp) { app =>
    val focus   = app.key("tab")
    val empty   = app.field("New task")
    val korean  = List("ㅇ", "우", "우유").traverse_(app.compose(_))
    // The IME uses this Enter.
    val inIme   = app.key("enter")
    val unmade  = app.nodeOf("우유")
    val done    = app.commit("우유")
    val enter   = app.key("enter")
    val byEnter = app.nodeOf("우유")
    val after   = app.field("New task")
    val add     = app.typeText("Eggs").flatMap(_ => app.click("Add"))
    val byAdd   = app.nodeOf("Eggs")
    val nothing = app.click("Add")
    Result.all(
      List(
        List(focus, korean, inIme, done, enter, add, nothing).sequence_ ==== Right(()),
        empty ==== Some(HeadlessApp.Field("", 0, 0, "")),
        unmade ==== None,
        Result.assert(byEnter.isDefined).log("Enter adds the task"),
        after ==== empty,
        Result.assert(byAdd.isDefined).log("Add adds the task"),
        app.field("New task") ==== empty,
        app.focused ==== app.fieldNode("New task"),
        Result.assert(app.drawnTexts.contains("14 of 14 open")).log(app.drawnTexts.toString),
        app.treesAgree ==== true,
      )
    )
  }

  def testLetters: Result = HeadlessApp.run(TodoApp) { app =>
    val focus = app.key("tab")
    val typed = List("ㅎㅎㅎ", "ㅋㅋ", "ㅠㅡㅠ").traverse { title =>
      for {
        _ <- app.typeText(title)
        _ <- app.key("enter")
        _ <- app.typeText(title)
        _ <- app.click("Add")
      } yield app.field("New task")
    }
    Result.all(
      List(
        focus ==== Right(()),
        typed ==== Right(List.fill(3)(HeadlessApp.Field("", 0, 0, "").some)),
        app.drawnTexts.filter(_.exists("ㅎㅋㅠ".contains(_))) ====
          List("ㅠㅡㅠ", "ㅠㅡㅠ", "ㅋㅋ", "ㅋㅋ", "ㅎㅎㅎ", "ㅎㅎㅎ"),
        app.treesAgree ==== true,
      )
    )
  }

  def testImages: Result = {
    def icon(bytes: gpui4s.core.ImageBytes): ImageSource = ImageSource.bytes(ImageFormat.Svg, bytes)
    val always = Set(Pictures.logo, icon(Pictures.check), icon(Pictures.up), icon(Pictures.cross))
    HeadlessApp.run(TodoApp) { app =>
      val before = app.drawnImages
      val done   = app.click("Done")
      val after  = app.drawnImages
      val open   = app.click("Open")
      Result.all(
        List(
          List(done, open).sequence_ ==== Right(()),
          before ==== always,
          after ==== always + icon(Pictures.circle),
          // The circle has no element any more.
          app.images.values.toSet ==== always,
          app.images.size ==== 4,
          // The picture, and 3 icons for each of the 12 tasks.
          app.imageNodes.length ==== 37,
          app.treesAgree ==== true,
        )
      )
    }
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
