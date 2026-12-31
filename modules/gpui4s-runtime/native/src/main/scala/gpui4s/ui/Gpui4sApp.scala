package gpui4s.ui

import gpui4s.runtime.{NativeBackend, UnsafeRun}

/** The `main` of an app on the desktop.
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
  * `main` returns after the main window closed and after `Cmd.quit`. When a person quits the app from the Dock or logs
  * out, macOS ends the process, and the code after `main` does not run. The runtime gets `WindowClosed` before that.
  *
  * While work with `askBeforeClose` runs, each of these ways shows the close question first. The answer "wait" and no
  * answer in some time both stop a logout.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
trait Gpui4sApp[F[*]: UnsafeRun, Model, Msg] extends AppEntry[F, Model, Msg] {

  /** macOS needs it on the main thread of the process, where Scala Native calls it. */
  final def main(args: Array[String]): Unit =
    runWith(NativeBackend.desktop) match {
      case Right(()) => ()
      case Left(_) => sys.exit(1)
    }
}
