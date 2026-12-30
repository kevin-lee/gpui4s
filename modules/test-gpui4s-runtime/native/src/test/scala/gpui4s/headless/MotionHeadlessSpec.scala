package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** A transition and an animation, from `view` to the layout of GPUI, with no message.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object MotionHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("a changed width moves to its new value, and update runs one time", testTransition),
    example("a new element moves in with an animation", testAnimation),
  )

  private enum Msg {
    case Grow
  }

  final private class MotionApp extends AppEntry[Id, Boolean, Msg] {
    val updates: AtomicReference[Int] = new AtomicReference(0)

    override def window: WindowOptions = WindowOptions("motion", 300.px, 200.px)

    override def program: Program[Id, Boolean, Msg] = Program(
      init = (false, Cmd.none),
      update = (msg, _) =>
        msg match {
          case Msg.Grow =>
            updates.updateAndGet(_ + 1)
            (true, Cmd.none)
        },
      view = isLarge => {
        val width = if (isLarge) 200.px else 100.px
        val added = button("new")
          .h(20.px)
          .animate(Style.empty.w(0.px), Style.empty.w(100.px), 200.ms, Easing.Linear)
        div
          .flex
          .flexCol(
            button("grow").w(width).h(20.px).transition(100.ms, Easing.Linear).onClick(Msg.Grow) ::
              Option.when(isLarge)(added).toList*
          )
      },
      subscriptions = _ => Sub.none,
    )
  }

  private def widthAfter(app: HeadlessApp, label: String, time: Int): Option[Float] = {
    val _ = List(app.advance(time), app.nextFrame()).sequence_
    app.bounds(label).map(_.width)
  }

  def testTransition: Result = {
    val entry = new MotionApp
    HeadlessApp.run(entry) { app =>
      val clicked = app.click("grow")
      val widths  = List(0, 50, 50, 50).map(widthAfter(app, "grow", _))
      Result.all(
        List(
          clicked ==== ().asRight,
          widths ==== List(100f, 150f, 200f, 200f).map(_.some),
          entry.updates.get ==== 1,
          Result.assert(app.treesAgree),
        )
      )
    }
  }

  def testAnimation: Result = {
    val entry = new MotionApp
    HeadlessApp.run(entry) { app =>
      val clicked = app.click("grow")
      val widths  = List(0, 50, 50, 100, 50).map(widthAfter(app, "new", _))
      Result.all(
        List(
          clicked ==== ().asRight,
          widths ==== List(0f, 25f, 50f, 100f, 100f).map(_.some),
        )
      )
    }
  }

}
