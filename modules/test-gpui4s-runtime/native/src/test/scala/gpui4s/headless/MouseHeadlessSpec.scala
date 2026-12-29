package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}

/** The mouse events, the scroll events and the styles of the states, from Scala to GPUI and back.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object MouseHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("each mouse event reaches update with its data, and the window shows it", testEvents),
    example("update gets each move of a frame, and view runs one time", testMoves),
    example("a node that a hover handler removes gets no more events, and the app continues", testRemove),
    example("the hover style and the active style change the window with no message", testStates),
    example("a list keeps its scroll offset when its siblings and its rows change", testScroll),
  )

  /** Collects the errors, because `onError` prints them by default. */
  private trait TestApp extends AppEntry[Id, List[String], String] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)
    val views: AtomicInteger                        = new AtomicInteger(0)

    def view(model: List[String]): Element[String]

    override def window: WindowOptions = WindowOptions("mouse", 300.px, 200.px)

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    /** The model has the messages, the last one first. */
    override def program: Program[Id, List[String], String] = Program(
      init = (List.empty, Cmd.none),
      update = (msg, model) => (msg :: model, Cmd.none),
      view = model => {
        val _ = views.incrementAndGet()
        view(model)
      },
      subscriptions = _ => Sub.none,
    )
  }

  private def at(position: gpui4s.core.Position): String =
    s"${position.x.value.toInt.show},${position.y.value.toInt.show}"

  private val box: Style = Style.empty.w(100.px).h(50.px)

  private def log(model: List[String]): Element[Nothing] = text(model.reverse.mkString(" "))

  final private class EventsApp extends TestApp {
    override def view(model: List[String]): Element[String] =
      div
        .flex
        .flexCol(
          div(text("box"))
            .withStyle(box)
            .onMouseDownWith(down => s"down ${down.button.show} ${at(down.position)}".some)
            .onMouseUpWith(up => s"up ${up.button.show} ${at(up.position)}".some)
            .onMouseMove(move => s"move ${at(move.position)}")
            .onHover(_.show)
            .onScrollWith {
              case ScrollEvent(_, ScrollDelta.InPixels(_, y), _) => s"scroll ${y.value.toInt.show}".some
              case ScrollEvent(_, ScrollDelta.InLines(_, _), _) => none
            },
          log(model),
        )
  }

  def testEvents: Result = {
    val entry = new EventsApp
    HeadlessApp.run(entry) { app =>
      val _       = app.moveTo(250f, 150f)
      val _       = app.nextFrame()
      val skipped = app.drawnTexts.lastOption.fold(0)(_.length)
      val actions = List(
        app.moveOver("box"),
        app.press("box"),
        app.release("box"),
        app.scroll("box", -7f),
        app.nextFrame(),
        app.moveTo(200f, 150f),
      )
      Result.all(
        List(
          actions.sequence_ ==== Right(()),
          app.drawnTexts.lastOption.map(_.drop(skipped).trim) ====
            Some("Entered move 50,25 down Left 50,25 up Left 50,25 scroll -7 Left"),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

  def testMoves: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] =
        div(div(text("box")).withStyle(box).onMouseMove(move => at(move.position)), log(model))
    }
    HeadlessApp.run(entry) { app =>
      val before  = entry.views.get
      val moves   = (1 to 20).toList.map(x => app.moveTo(x.toFloat, 1f))
      val waiting = entry.views.get
      val frame   = app.nextFrame()
      Result.all(
        List(
          (frame :: moves).sequence_ ==== Right(()),
          waiting ==== before,
          entry.views.get ==== before + 1,
          app.drawnTexts ==== List("box", (1 to 20).toList.map(x => s"${x.show},1").mkString(" ")),
        )
      )
    }
  }

  def testRemove: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] = {
        val first = div(text("first")).withStyle(box).onHover(_.show).onMouseMove(_ => "move").key(1)
        val rows  = if (model.contains("Entered")) List.empty else List(first)
        div(rows ::: List(button("next").withStyle(box).onClick("click").key(2), log(model).key(3))*)
      }
    }
    HeadlessApp.run(entry) { app =>
      val _     = app.moveOver("first")
      val gone  = app.nodeOf("first")
      val _     = app.nextFrame()
      val click = app.click("next")
      Result.all(
        List(
          gone ==== None,
          click ==== Right(()),
          app.drawnTexts.headOption ==== Some("next"),
          app.drawnTexts.lastOption.map(_.endsWith("click")) ==== Some(true),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testStates: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] =
        div
          .flex
          .flexCol(
            div(text("box")).withStyle(box).hover(Style.empty.w(150.px)).active(Style.empty.w(200.px)),
            div(text("other")).withStyle(box),
          )
    }
    HeadlessApp.run(entry) { app =>
      def width: Option[Float] = app.bounds("box").map(_.width)
      val away                 = app.moveOver("other").map(_ => width)
      val hover                = app.moveOver("box").map(_ => width)
      val active               = app.press("box").map(_ => width)
      val released             = app.release("box").map(_ => width)
      Result.all(
        List(
          away ==== Right(Some(100f)),
          hover ==== Right(Some(150f)),
          active ==== Right(Some(200f)),
          released ==== Right(Some(150f)),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testScroll: Result = {
    val entry = new TestApp {
      override def view(model: List[String]): Element[String] = {
        val rows   = (1 to 6).toList.map { n =>
          button(s"row ${n.show}").w(100.px).h(40.px).flexShrink(gpui4s.core.FlexFactor(0f)).onClick(s"$n").key(n)
        }
        // A click removes the row 6, puts a new element before the list, and gives the outer element a listener.
        val header = if (model.isEmpty) List.empty else List(div(text("header")).h(10.px).key("header".length))
        val list   = div(rows.take(6 - model.length)*).flex.flexCol.w(100.px).h(80.px).overflowYScroll.key(0)
        val outer  = div(header ::: List(list)*)
        if (model.isEmpty) outer else outer.onScroll(_ => "scroll")
      }
    }
    HeadlessApp.run(entry) { app =>
      def top: Option[Float] = app.bounds("row 1").map(_.y)
      val first              = top
      val scrolled           = app.scroll("row 1", -50f).map(_ => top)
      val clicked            = app.click("row 3").map(_ => top)
      Result.all(
        List(
          first ==== Some(0f),
          scrolled ==== Right(Some(-50f)),
          clicked ==== Right(Some(-40f)),
          app.nodeOf("row 6") ==== None,
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

}
