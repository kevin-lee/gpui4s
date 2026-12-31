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

    /** Puts a window before the other ones of the app. */
    case BringToFront[F[*], Msg](window: WindowTarget) extends Action[F, Msg]

    /** Asks for the text in the clipboard. */
    case ReadClipboard[F[*], Msg](toMsg: Either[ClipboardError, Option[String]] => Msg) extends Action[F, Msg]

    case WriteClipboard[F[*], Msg](text: String) extends Action[F, Msg]

    /** Shows the dialog of the platform that opens files. */
    case OpenFiles[F[*], Msg](
      options: OpenOptions,
      toMsg: Either[FileDialogError, Option[List[PickedFile]]] => Msg,
    ) extends Action[F, Msg]

    /** The same for folders. */
    case OpenFolders[F[*], Msg](
      options: OpenOptions,
      toMsg: Either[FileDialogError, Option[List[FilePath]]] => Msg,
    ) extends Action[F, Msg]

    /** Shows the dialog of the platform that asks for the place of a new file. */
    case ChooseSavePath[F[*], Msg](
      options: SaveOptions,
      toMsg: Either[FileDialogError, Option[FilePath]] => Msg,
    ) extends Action[F, Msg]

    case ReadFile[F[*], Msg](
      file: PickedFile,
      range: ReadRange,
      toMsg: Either[FileReadError, FileContent] => Msg,
    ) extends Action[F, Msg]

    /** Asks for the place and writes the file, or gives it to the browser. */
    case SaveFile[F[*], Msg](
      options: SaveOptions,
      content: FileContent,
      toMsg: Either[FileSaveError, SaveResult] => Msg,
      onClose: OnClose,
    ) extends Action[F, Msg]

    /** The second half of `SaveFile`. The runtime makes it when the person selected a place. */
    case WriteFile[F[*], Msg](
      path: FilePath,
      content: FileContent,
      toMsg: Either[FileSaveError, SaveResult] => Msg,
      onClose: OnClose,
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
    *
    * Each window has its own focus, and the command does not bring the window of the element to the front. When several
    * windows show the handle, the main one gets it, and then the first one in the list of the app.
    */
  def focus[F[*], Msg](handle: FocusHandle): Cmd[F, Msg] = Cmd(Chain.one(Action.Focus(handle)))

  /** Puts the extra window with this key before the other windows of the app, and gives it the keyboard. When no window
    * has the key after the update, `onError` gets the problem. A new window comes to the front without it.
    */
  def bringToFront[F[*], Msg, K: ToKey](key: K): Cmd[F, Msg] =
    Cmd(Chain.one(Action.BringToFront(WindowTarget.Extra(summon[ToKey[K]].toKey(key)))))

  /** The same as [[bringToFront]] for the main window. */
  def bringMainToFront[F[*], Msg]: Cmd[F, Msg] = Cmd(Chain.one(Action.BringToFront(WindowTarget.Main)))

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

  /** Shows the dialog that opens files. `None` means that the person cancelled.
    *
    * The app continues to work while the dialog is open. On the desktop, a person can use the window in that time, and
    * open a second dialog. An app that wants only one keeps that in its model. A browser on macOS gives the page no click
    * and no key until the dialog closes. [[readFile]] reads the content.
    *
    * A browser shows its file chooser only soon after a click or a key, so use the command in the `update` of such an
    * event. Else the result is `FileDialogError.NotAllowed`. A browser before Chrome 113, Firefox 91 or Safari 16.4 does
    * not tell about a cancel, and then no message arrives.
    *
    * Safari keeps Command+O for its own dialog, which opens the file in Safari and not in the app. So give a person a
    * button too. [[KeyBinding]] has more about such keys.
    */
  def openFiles[F[*], Msg](options: OpenOptions)(
    toMsg: Either[FileDialogError, Option[List[PickedFile]]] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.OpenFiles(options, toMsg)))

  /** The same as [[openFiles]] for folders, with their paths. A browser gives no folder, so the result there is
    * `FileDialogError.Unavailable`.
    */
  def openFolders[F[*], Msg](options: OpenOptions)(
    toMsg: Either[FileDialogError, Option[List[FilePath]]] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.OpenFolders(options, toMsg)))

  /** The largest file that [[readFile]] reads. */
  val DefaultReadLimit: ByteCount = 64.mb

  /** Reads all bytes of a file that has at most [[DefaultReadLimit]] bytes. A larger file gives `FileReadError.TooLarge`,
    * and nothing is read. For more, use [[readFileUpTo]] or [[readFilePart]].
    *
    * The app continues to work while the platform reads. The content is then in memory. In a browser, the bytes are also
    * copied one time on the thread of the page. For the WebAssembly output of Scala.js, that takes about 6 ms for each
    * megabyte, and the window does not react in that time.
    */
  def readFile[F[*], Msg](file: PickedFile)(toMsg: Either[FileReadError, FileContent] => Msg): Cmd[F, Msg] =
    readFileUpTo(file, DefaultReadLimit)(toMsg)

  /** The same as [[readFile]] with another limit. No file can have more than `ReadRange.MaxLength` bytes, and a browser
    * can have a lower limit.
    */
  def readFileUpTo[F[*], Msg](file: PickedFile, limit: ByteCount)(
    toMsg: Either[FileReadError, FileContent] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.ReadFile(file, ReadRange.Whole(limit), toMsg)))

  /** Reads at most `length` bytes, starting after the first `from` bytes. The content is shorter at the end of the file,
    * and empty after it. So an app can read a very large file in parts: it asks for the next part when it got one.
    */
  def readFilePart[F[*], Msg](file: PickedFile, from: ByteCount, length: ByteCount)(
    toMsg: Either[FileReadError, FileContent] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.ReadFile(file, ReadRange.Part(from, length), toMsg)))

  /** Saves a new file: `Cmd.saveFile(SaveOptions.named("cards.txt"), FileContent.ofText(text))(Msg.Saved(_))`.
    *
    * On the desktop, it shows the dialog for the place and the name, and then writes the file. When a file with this name
    * exists, the dialog asks if the app can replace it.
    *
    * In a browser, the file is a download with the name of the options. The result is then `SaveResult.Downloading`,
    * because a page does not learn what happens to a download.
    *
    * With `askBeforeClose`, a close asks the person while the platform writes the file.
    */
  def saveFile[F[*], Msg](options: SaveOptions, content: FileContent)(
    toMsg: Either[FileSaveError, SaveResult] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.SaveFile(options, content, toMsg, OnClose.Ignore)))

  /** Shows the dialog that asks for the place and the name of a new file, and gives only its path. `None` means that the
    * person cancelled. The app writes the file itself, for example when its content does not fit into memory.
    *
    * It works only on the desktop. In a browser, the result is `FileDialogError.Unavailable`, so use [[saveFile]] there.
    */
  def chooseSavePath[F[*], Msg](options: SaveOptions)(
    toMsg: Either[FileDialogError, Option[FilePath]] => Msg
  ): Cmd[F, Msg] = Cmd(Chain.one(Action.ChooseSavePath(options, toMsg)))

  /** Ends the app, as a click on the close button does. While work with `askBeforeClose` runs, a person gets the
    * question first, also for work of the same command.
    */
  def quit[F[*], Msg]: Cmd[F, Msg] = Cmd(Chain.one(Action.Quit()))

  /** Ends the app at once, with no question. The results of the work that still runs are ignored. */
  def quitNow[F[*], Msg]: Cmd[F, Msg] = Cmd(Chain.one(Action.QuitNow()))

  extension [F[*], Msg](cmd: Cmd[F, Msg]) {

    /** Marks all effects of this command, and the writing of [[saveFile]], as important. While one of them runs, a close
      * asks the person: quit now, or wait. After "wait", the app closes when no marked effect is left.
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
      case Action.BringToFront(window) => Action.BringToFront(window)
      case Action.ReadClipboard(toMsg) => Action.ReadClipboard(toMsg)
      case Action.WriteClipboard(text) => Action.WriteClipboard(text)
      case Action.OpenFiles(options, toMsg) => Action.OpenFiles(options, toMsg)
      case Action.OpenFolders(options, toMsg) => Action.OpenFolders(options, toMsg)
      case Action.ChooseSavePath(options, toMsg) => Action.ChooseSavePath(options, toMsg)
      case Action.ReadFile(file, range, toMsg) => Action.ReadFile(file, range, toMsg)
      case Action.SaveFile(options, content, toMsg, _) => Action.SaveFile(options, content, toMsg, OnClose.Ask)
      case Action.WriteFile(path, content, toMsg, _) => Action.WriteFile(path, content, toMsg, OnClose.Ask)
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
