package gpui4s.core

import cats.derived.*
import cats.data.Chain
import cats.{Eq, Monoid, Show}

/** Work that the runtime starts after an update. It is data, so `update` stays a pure function.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class Cmd[F[*], Msg](actions: Chain[Cmd.Action[F, Msg]])
object Cmd {

  /** What a close does while an effect runs. */
  enum OnClose derives Eq, Show {

    /** The app closes, and the result of the effect is ignored. */
    case Ignore

    /** A person gets the question of the app first: quit now, or wait. */
    case Ask
  }

  enum Action[F[*], Msg] {

    /** The runtime gives a failure to the error function of the app. */
    case Effect[F[*], Msg](run: () => F[Msg], onClose: OnClose) extends Action[F, Msg]

    /** `toMsg` makes a message from the result and from a failure. */
    case Attempt[F[*], A, Msg](run: () => F[A], toMsg: Either[Throwable, A] => Msg, onClose: OnClose)
        extends Action[F, Msg]

    /** Gives the focus of the keyboard to the element with this handle. */
    case Focus[F[*], Msg](handle: FocusHandle) extends Action[F, Msg]

    /** Asks for the text in the clipboard. */
    case ReadClipboard[F[*], Msg](toMsg: Either[ClipboardError, Option[String]] => Msg) extends Action[F, Msg]

    case WriteClipboard[F[*], Msg](text: String) extends Action[F, Msg]

    /** Shows the dialog of the platform that opens files. */
    case OpenFiles[F[*], Msg](
      options: OpenOptions,
      toMsg: Either[FileDialogError, Option[List[FilePath]]] => Msg,
    ) extends Action[F, Msg]

    /** The same for folders. */
    case OpenFolders[F[*], Msg](
      options: OpenOptions,
      toMsg: Either[FileDialogError, Option[List[FilePath]]] => Msg,
    ) extends Action[F, Msg]

    /** Shows the dialog of the platform that asks for the place of a new file. */
    case SaveFile[F[*], Msg](
      options: SaveOptions,
      toMsg: Either[FileDialogError, Option[FilePath]] => Msg,
    ) extends Action[F, Msg]

    /** Ends the app. While work with [[OnClose.Ask]] runs, a person gets the question first. */
    case Quit[F[*], Msg]() extends Action[F, Msg]

    /** Ends the app at once. */
    case QuitNow[F[*], Msg]() extends Action[F, Msg]
  }

  def none[F[*], Msg]: Cmd[F, Msg] = Cmd(Chain.empty)

  /** Runs an effect that gives a message.
    * The parameter is by name, because `Id`, `Try` and `Future` start their work when the value is made.
    * So the work starts when the runtime runs the command, not when `update` makes it.
    */
  def effect[F[*], Msg](fa: => F[Msg]): Cmd[F, Msg] = Cmd(Chain.one(Action.Effect(() => fa, OnClose.Ignore)))

  /** Runs an effect, and makes a message from its result or its failure. */
  def attempt[F[*], A, Msg](fa: => F[A])(toMsg: Either[Throwable, A] => Msg): Cmd[F, Msg] =
    Cmd(Chain.one(Action.Attempt(() => fa, toMsg, OnClose.Ignore)))

  /** Gives the focus of the keyboard to the element that has this handle after the update, and scrolls it into view.
    * When no element has it, `onError` gets the problem, and the focus stays where it is.
    */
  def focus[F[*], Msg](handle: FocusHandle): Cmd[F, Msg] = Cmd(Chain.one(Action.Focus(handle)))

  /** Asks for the text in the clipboard. `None` means that the clipboard has no text. A person can paste into a `textField`
    * without this command.
    *
    * A browser can ask the person first, or refuse. It answers only soon after a click or a key, so use the command in the
    * `update` of such an event.
    */
  def readClipboard[F[*], Msg](toMsg: Either[ClipboardError, Option[String]] => Msg): Cmd[F, Msg] =
    Cmd(Chain.one(Action.ReadClipboard(toMsg)))

  /** Puts a text into the clipboard. On a page with no clipboard, for example one without HTTPS, it only writes a warning
    * to the console of the browser.
    */
  def writeClipboard[F[*], Msg](text: String): Cmd[F, Msg] = Cmd(Chain.one(Action.WriteClipboard(text)))

  /** Shows the dialog that opens files, and gives the paths. `None` means that the person cancelled.
    *
    * The app continues to work while the dialog is open, so a person can open a second one. An app that wants only one
    * keeps that in its model. The app reads the files itself, for example with `Cmd.attempt`.
    *
    * A browser has no such dialog, and gives `FileDialogError.Unavailable`.
    */
  def openFiles[F[*], Msg](options: OpenOptions)(
    toMsg: Either[FileDialogError, Option[List[FilePath]]] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.OpenFiles(options, toMsg)))

  /** The same as [[openFiles]] for folders. */
  def openFolders[F[*], Msg](options: OpenOptions)(
    toMsg: Either[FileDialogError, Option[List[FilePath]]] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.OpenFolders(options, toMsg)))

  /** Shows the dialog that asks for the place and the name of a new file, and gives its path. `None` means that the person
    * cancelled. When a file with this name exists, the dialog asks if the app can replace it. The app writes the file
    * itself.
    *
    * A browser has no such dialog, and gives `FileDialogError.Unavailable`.
    */
  def saveFile[F[*], Msg](options: SaveOptions)(
    toMsg: Either[FileDialogError, Option[FilePath]] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.SaveFile(options, toMsg)))

  /** Ends the app, as a click on the close button does. While work with `askBeforeClose` runs, a person gets the
    * question first, also for work of the same command.
    */
  def quit[F[*], Msg]: Cmd[F, Msg] = Cmd(Chain.one(Action.Quit()))

  /** Ends the app at once, with no question. The results of the work that still runs are ignored. */
  def quitNow[F[*], Msg]: Cmd[F, Msg] = Cmd(Chain.one(Action.QuitNow()))

  extension [F[*], Msg](cmd: Cmd[F, Msg]) {

    /** Marks all effects of this command as important. While one of them runs, a close asks the person: quit now, or
      * wait. After "wait", the app closes when no marked effect is left.
      *
      * An effect is done when it has a result or a failure, and `update` got its message.
      *
      * {{{
      * Cmd.attempt(save(document))(Msg.Saved(_)).askBeforeClose
      * }}}
      */
    def askBeforeClose: Cmd[F, Msg] = Cmd(cmd.actions.map {
      case Action.Effect(run, _) => Action.Effect(run, OnClose.Ask)
      case Action.Attempt(run, toMsg, _) => Action.Attempt(run, toMsg, OnClose.Ask)
      case Action.Focus(handle) => Action.Focus(handle)
      case Action.ReadClipboard(toMsg) => Action.ReadClipboard(toMsg)
      case Action.WriteClipboard(text) => Action.WriteClipboard(text)
      case Action.OpenFiles(options, toMsg) => Action.OpenFiles(options, toMsg)
      case Action.OpenFolders(options, toMsg) => Action.OpenFolders(options, toMsg)
      case Action.SaveFile(options, toMsg) => Action.SaveFile(options, toMsg)
      case Action.Quit() => Action.Quit()
      case Action.QuitNow() => Action.QuitNow()
    })
  }

  /** The actions of the left command start first. */
  given cmdMonoid[F[*], Msg]: Monoid[Cmd[F, Msg]] with {
    override def empty: Cmd[F, Msg] = Cmd.none

    override def combine(x: Cmd[F, Msg], y: Cmd[F, Msg]): Cmd[F, Msg] = Cmd(x.actions ++ y.actions)
  }

}
