package effects

import gpui4s.ui.*

import scala.concurrent.{Future, Promise}
import scala.scalajs.js
import scala.util.Try

/** Slow work in a browser. `sbt effectsJS/webPage` makes the page and prints how to open it.
  *
  * A page has one thread and cannot sleep, so timers take the place of the slow work. "Save" needs 10 seconds. When a
  * person closes the tab during that time, the browser asks first.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object EffectsApp extends Gpui4sApp[Future, Effects.Model, Effects.Msg] {

  override def window: WindowOptions = WindowOptions.titled("Effects")

  override def program: Program[Future, Effects.Model, Effects.Msg] =
    Program(
      init = (Effects.initial, Cmd.none),
      update = Effects.update(load, save),
      view = Effects.view,
      subscriptions = _ => Sub.none,
    )

  /** Takes the place of a download. */
  private def load(work: Effects.Work): Future[String] =
    after(1000d) {
      work match {
        case Effects.Work.Succeeds => "a text from a timer"
        case Effects.Work.Fails => sys.error("no connection")
      }
    }

  /** Takes the place of an upload. */
  private def save(work: Effects.Work): Future[Unit] =
    after(10000d) {
      work match {
        case Effects.Work.Succeeds => ()
        case Effects.Work.Fails => sys.error("the disk is full")
      }
    }

  private def after[A](millis: Double)(result: => A): Future[A] = {
    val promise = Promise[A]()
    val _       = js.timers.setTimeout(millis) {
      val _ = promise.complete(Try(result))
    }
    promise.future
  }

}
