package gpui4s.ui

import gpui4s.runtime.{UnsafeRun, WebBackend}

import scala.scalajs.concurrent.JSExecutionContext

/** The `main` of an app in a browser. The source of the app is the same as for the desktop.
  *
  * {{{
  * import gpui4s.ui.*
  *
  * object CounterApp extends Gpui4sApp[Id, Counter.Model, Counter.Msg] {
  *   override def window: WindowOptions = WindowOptions.titled("Counter")
  *   override def program: Program[Id, Counter.Model, Counter.Msg] = Counter.program
  * }
  * }}}
  *
  * `main` returns before the window opens, and the browser owns the event loop. The window is a canvas with the size of
  * the body of the page, so the size in `window` has no effect. The title becomes the title of the page.
  *
  * A page has only 1 window. When `windows` gives more, `onError` gets `RuntimeError.NotSupported` one time, and the app
  * gets the `onClose` message of each one.
  *
  * A page cannot close its own tab. After `Cmd.quit` and `Cmd.quitNow`, the app ends and its canvas goes away. The other
  * HTML of the page stays. The page must load again to start the app again.
  *
  * While work with `askBeforeClose` runs, the browser asks a person before the tab closes or loads again. It shows its
  * own text, and not the one of `closeQuestion`. It asks only after the person used the page, and mobile browsers can
  * close a page with no question. `Cmd.quit` shows `closeQuestion` in the window.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
trait Gpui4sApp[F[*]: UnsafeRun, Model, Msg] extends AppEntry[F, Model, Msg] {

  final def main(args: Array[String]): Unit =
    WebBackend
      .load()
      .foreach { loaded =>
        // `onStartError` got the reason, and a page has no exit code.
        val _ = runWithLoaded(loaded)
      }(JSExecutionContext.queue)
}
