package gpui4s.ui

import cats.syntax.all.*
import gpui4s.core.{AppWindow, CloseQuestion, KeyBinding, Menu, Program, WindowOptions}
import gpui4s.runtime.*

import scala.annotation.unused

/** What an app gives to gpui4s. `Gpui4sApp` adds the `main` of the platform.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
trait AppEntry[F[*], Model, Msg] {

  /** The main window of the app. When it closes, the app ends, also when [[windows]] gives more windows. */
  def window: WindowOptions

  /** The extra windows that are open. The default has none.
    *
    * It runs after each change of the model. A window opens when its key comes into the list, and closes when the key goes
    * away. The close button of an extra window sends its `onClose` message, so the app decides. [[gpui4s.core.AppWindow]]
    * has an example.
    *
    * A browser allows only 1 window for each page. There, `onError` gets `RuntimeError.NotSupported` one time, and the app
    * gets the `onClose` message of each window.
    */
  def windows(@unused model: Model): List[AppWindow[Msg]] = List.empty

  def program: Program[F, Model, Msg]

  /** What a person gets when the app must close while work with `askBeforeClose` runs. The default is in English.
    * Override it to change or translate the text. An app that marks no work never shows it.
    */
  def closeQuestion: CloseQuestion = CloseQuestion.default

  /** The keys of the actions of the app. The default has none.
    * {{{
    * override def keyBindings(model: Model): List[KeyBinding] =
    *   List(KeyBinding(Shortcut.secondary(KeyName("s")), Save))
    * }}}
    *
    * It runs after each change of the model, so an app can let a person change the keys. Several bindings can have the
    * same action. When several ones have the same keys, the element nearest to the focus that handles one of their
    * actions decides, and for one element the first binding in the list.
    */
  def keyBindings(@unused model: Model): List[KeyBinding] = List.empty

  /** The menus in the menu bar of the platform. The default has the menus that each Mac app has, for example with "Quit"
    * and "Copy". An app that gives its own list puts them where it wants:
    * {{{
    * override def menus(model: Model): List[Menu] =
    *   List(Menu.app, Menu("File")(MenuItem("Save", Save)), Menu.edit, Menu.window)
    * }}}
    *
    * It runs after each change of the model. A browser has no menu bar: the default menus do nothing there, and for other
    * ones `onError` gets `RuntimeError.NotSupported` one time.
    */
  def menus(@unused model: Model): List[Menu] = Menu.standard

  /** Gets each problem that occurs after the start, on the User Interface (UI) thread. Most of them do not end the app.
    * It prints one line to the standard error stream, which is the console of a browser. Override it to do something
    * different.
    */
  def onError(error: RuntimeError): Unit = AppEntry.printError(error.message)

  /** Gets the reason when the app does not start. After it, a process on the desktop ends with the exit code 1.
    * It prints one line to the standard error stream. Override it to do something different, for example to end the
    * process with a different exit code.
    *
    * In a browser, the window opens after the start. When it cannot open, or when the browser has no graphics that GPUI
    * can use, `onError` gets `RuntimeError.StartFailed`.
    */
  def onStartError(error: StartError): Unit = AppEntry.printError(error.message)

  /** Runs the app with a backend. On the desktop it returns when the app ends. */
  final private[gpui4s] def runWith(backend: Backend)(using UnsafeRun[F]): Either[StartError, Unit] =
    runWithLoaded(backend.asRight)

  /** The same for a backend that must load first, and that did not load for a `Left`. */
  final private[gpui4s] def runWithLoaded(
    loaded: Either[BackendError, Backend]
  )(using UnsafeRun[F]): Either[StartError, Unit] =
    loaded
      .leftMap(StartError.BackendFailed(_))
      .flatMap(Runtime.start(program, window, closeQuestion, keyBindings, menus, windows, _)(onError))
      .leftMap { error =>
        val _ = Either.catchNonFatal(onStartError(error))
        error
      }
}
object AppEntry {
  private def printError(message: String): Unit = System.err.println(s"[gpui4s] $message")
}
