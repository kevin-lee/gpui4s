package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** A canvas with the reference backend: when the runtime draws, and what crosses.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object CanvasSpec extends Properties {

  override def tests: List[Test] = List(
    example("a canvas draws when the backend knows its size, and again for each other size", testSize),
    example("a new view draws again, and only a different drawing crosses", testView),
    example("a canvas in an equal memo and in a row of a list draws", testInside),
    example("a function that throws keeps the drawing, and the next view draws for the new size", testThrows),
    example("a canvas that is gone needs no drawing", testGone),
    example("a canvas as the first element is inside a div, and it sends its clicks", testRoot),
  )

  final private case class App(backend: ReferenceBackend, errors: AtomicReference[List[RuntimeError]]) {
    def canvas: NodeId = backend.canvases.headOption.getOrElse(NodeId(-1L))

    def texts: List[String] =
      backend.canvases.flatMap(backend.drawing).collect { case Paint.Text(content, _, _, _, _) => content }

    def click(): Unit = backend.tree.nodes.toList.foreach {
      case (id, ReferenceNode.Canvas(_, listeners, _, _)) if listeners.contains(EventKind.Click) =>
        backend.send(List(Event.Click(id, ClickSource.Mouse, Position(1.px, 1.px), Set.empty, ClickCount(1))))
      case (_, _) => ()
    }
  }

  /** Each click adds 1 to the model. */
  private def start(view: Int => Element[Int]): App = {
    val app = App(ReferenceBackend.create(), new AtomicReference(List.empty))
    val _   = Runtime.start(
      Program[Id, Int, Int]((0, Cmd.none), (msg, model) => (model + msg, Cmd.none), view, _ => Sub.none),
      WindowOptions("test", 300.px, 200.px),
      CloseQuestion.default,
      _ => List.empty,
      _ => List.empty,
      _ => List.empty,
      app.backend,
    ) { error =>
      val _ = app.errors.updateAndGet(error :: _)
    }
    app.backend.send(List(Event.WindowOpened(WindowId(1L))))
    app
  }

  private def label(text: String): List[Paint] = List(Paint.text(text, 0f, 0f))

  private def sizeOf(size: CanvasSize): List[Paint] = label(show"${size.width.toInt} x ${size.height.toInt}")

  def testSize: Result = {
    val app    = start(_ => div(canvas(sizeOf)))
    val before = app.texts
    app.backend.resizeCanvas(app.canvas, CanvasSize(20f, 10f))
    val first  = app.texts
    app.backend.resizeCanvas(app.canvas, CanvasSize(30f, 10f))
    Result.all(
      List(
        (before, first, app.texts) ==== ((List.empty, List("20 x 10"), List("30 x 10"))),
        app.errors.get ==== List.empty,
      )
    )
  }

  def testView: Result = {
    val calls = new AtomicReference(0)
    val app   = start { model =>
      div(
        canvas { size =>
          val _ = calls.updateAndGet(_ + 1)
          label(show"${model / 2} ${size.width.toInt}")
        }.onClick(1)
      )
    }
    app.click()
    // No size, no call.
    val none  = calls.get
    app.backend.resizeCanvas(app.canvas, CanvasSize(20f, 10f))
    val steps = List.fill(3) {
      val before = app.backend.batches
      app.click()
      (app.texts, app.backend.batches - before)
    }
    Result.all(
      List(
        none ==== 0,
        // The model is 2, 3 and 4 then.
        steps ==== List((List("1 20"), 1), (List("1 20"), 0), (List("2 20"), 1)),
        calls.get ==== 4,
      )
    )
  }

  def testInside: Result = {
    val app   = start { model =>
      div(
        memo("same")(_ => canvas(sizeOf)),
        virtualList(Vector("a", "b"), 20.px)(_.length)(name => canvas(_ => label(show"$name $model")).onClick(1)),
      )
    }
    app.backend.drawFrame()
    val first = app.texts.toSet
    app.click()
    Result.all(
      List(
        first ==== Set("300 x 200", "a 0", "b 0"),
        // Each of the 2 rows sent a click.
        app.texts.toSet ==== Set("300 x 200", "a 2", "b 2"),
      )
    )
  }

  @SuppressWarnings(Array("org.wartremover.warts.Throw"))
  def testThrows: Result = {
    val cause = new RuntimeException("draw")
    val app   = start(model =>
      div(canvas(size => if (size.width > 25f && model < 1) throw cause else sizeOf(size)).onClick(1))
    ) // scalafix:ok
    app.backend.resizeCanvas(app.canvas, CanvasSize(20f, 10f))
    app.backend.resizeCanvas(app.canvas, CanvasSize(30f, 10f))
    val kept  = app.texts
    val error = app.errors.get
    app.click()
    Result.all(
      List(
        (kept, app.texts) ==== ((List("20 x 10"), List("30 x 10"))),
        error ==== List(RuntimeError.AppFailed(AppFunction.View, cause)),
      )
    )
  }

  def testGone: Result = {
    val app = start(model => div(if (model > 0) text("gone") else canvas(sizeOf).onClick(1)))
    app.backend.resizeCanvas(app.canvas, CanvasSize(20f, 10f))
    val old = app.canvas
    app.click()
    app.backend.resizeCanvas(old, CanvasSize(30f, 10f))
    Result.all(
      List(
        app.backend.canvases ==== List.empty,
        app.errors.get ==== List(RuntimeError.HandlerNotFound(old)),
        app.backend.unusedNodes ==== Set.empty,
      )
    )
  }

  def testRoot: Result = {
    val app = start(model => canvas(_ => label(model.show)).onClick(1))
    app.backend.drawFrame()
    app.click()
    Result.all(
      List(
        app.texts ==== List("1"),
        app.backend.shape(WindowId(1L)).map(_.nodes.length) ==== 2.some,
      )
    )
  }

}
