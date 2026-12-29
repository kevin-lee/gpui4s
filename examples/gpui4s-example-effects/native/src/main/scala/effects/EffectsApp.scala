package effects

import gpui4s.ui.*

import java.util.concurrent.TimeUnit
import scala.concurrent.{blocking, ExecutionContext, Future}

/** Slow work on another thread, in a real window: `sbt effectsNative/run`.
  *
  * "Save" needs 10 seconds. A close during that time shows the question "quit now or wait".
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

  /** Takes the place of a download. It gives the name of its thread after 1 second. */
  @SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
  private def load(work: Effects.Work): Future[String] =
    Future {
      blocking(TimeUnit.SECONDS.sleep(1L))
      work match {
        case Effects.Work.Succeeds => s"a text from the thread ${Thread.currentThread().getName}"
        case Effects.Work.Fails => sys.error("no connection")
      }
    }(ExecutionContext.global)

  /** Takes the place of an upload. */
  @SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
  private def save(work: Effects.Work): Future[Unit] =
    Future {
      blocking(TimeUnit.SECONDS.sleep(10L))
      work match {
        case Effects.Work.Succeeds => ()
        case Effects.Work.Fails => sys.error("the disk is full")
      }
    }(ExecutionContext.global)

}
