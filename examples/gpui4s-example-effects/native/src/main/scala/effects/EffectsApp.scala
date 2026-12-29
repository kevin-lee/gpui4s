package effects

import gpui4s.ui.*

import java.util.concurrent.TimeUnit
import scala.concurrent.{blocking, ExecutionContext, Future}

/** Slow work on another thread, in a real window: `sbt effectsNative/run`.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object EffectsApp extends Gpui4sApp[Future, Effects.Model, Effects.Msg] {

  override def window: WindowOptions = WindowOptions.titled("Effects")

  override def program: Program[Future, Effects.Model, Effects.Msg] =
    Program(
      init = (Effects.initial, Cmd.none),
      update = Effects.update(load),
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

}
