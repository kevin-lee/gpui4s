package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

/** A canvas in a GPUI window: Scala draws inside the frame for the size that GPUI gives.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object CanvasHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("the first frame has the drawing for the real size, and a new size gives a new drawing", testCanvas)
  )

  private enum Msg {
    case Grow
  }

  private object CanvasApp extends AppEntry[Id, Int, Msg] {
    override def window: WindowOptions = WindowOptions("canvas", 300.px, 200.px)

    override def program: Program[Id, Int, Msg] = Program(
      init = (0, Cmd.none),
      update = (msg, model) => msg match { case Msg.Grow => (model + 1, Cmd.none) },
      view = model =>
        div
          .flex
          .flexCol(
            button("grow").h(20.px).onClick(Msg.Grow),
            canvas { size =>
              val green = Color.rgb(0x2e7d32)
              List(
                Paint.rect(0f, 0f, size.width / 2f, size.height).bg(green),
                Paint.fill(Path.circle(20f, 20f, 10f), green),
                Paint.text(show"$model: ${size.width.toInt} x ${size.height.toInt}", 0f, 0f),
              )
            }.w((100 + model * 50).px).h(40.px),
          ),
      subscriptions = _ => Sub.none,
    )
  }

  def testCanvas: Result = HeadlessApp.run(CanvasApp) { app =>
    val first   = app.drawnTexts
    val clicked = app.click("grow")
    Result.all(
      List(
        first ==== List("grow", "0: 100 x 40"),
        clicked ==== ().asRight,
        app.drawnTexts ==== List("grow", "1: 150 x 40"),
        Result.assert(app.treesAgree),
      )
    )
  }

}
