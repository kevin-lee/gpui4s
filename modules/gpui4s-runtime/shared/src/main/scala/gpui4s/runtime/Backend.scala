package gpui4s.runtime

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.{FileContent, FilePath, FileReadError, FileSaveError, PickedFile, PlatformFeature, ReadRange}

/** Moves bytes to and from the code that draws the User Interface (UI). It knows nothing about messages and models.
  *
  * No function throws. The runtime calls each function except [[wake]] on the UI thread, and the backend calls the
  * callbacks there.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
trait Backend {

  /** The version of the protocol on the other side. */
  def protocolVersion: Int

  /** What this platform does not have. The runtime reports each one to the app when the app uses it. */
  def missing: Set[PlatformFeature]

  /** Opens the first window and starts to send events.
    *
    * On the desktop it returns when the app ends. On the web it returns at once.
    *
    * @param config the first batch of commands. It makes the first tree and opens the window
    */
  def start(config: Array[Byte], callbacks: Backend.Callbacks): Either[BackendError, Unit]

  /** Applies a batch of commands. A batch with an error changes nothing.
    * The runtime can call it while the backend calls `onEvent`.
    */
  def apply(batch: Array[Byte]): Either[BackendError, Unit]

  /** Asks the backend to call `onWake` soon on the UI thread. Each thread can call it, and it does not wait.
    *
    * Several calls can give one call of `onWake`, which comes after the last of them.
    * It does nothing before the start and after the end of the app.
    */
  def wake(): Unit

  /** The files of this platform. */
  def files: FileAccess
}

/** Reads and saves files. The bytes do not go through the protocol, because they can be many.
  *
  * No function throws or waits. Each `onDone` gets one call, on each thread, before or after the function returns.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
trait FileAccess {

  /** @param file a file, and not a folder */
  def read(file: PickedFile, range: ReadRange)(onDone: Either[FileReadError, FileContent] => Unit): Unit

  def saving: FileSaving
}

/** What a platform does with the content of a new file. */
enum FileSaving {

  /** A dialog gives the path first. */
  case ToPath(write: (FilePath, FileContent, Either[FileSaveError, Unit] => Unit) => Unit)

  /** A browser gets the name and the content, and tells nothing about the end. */
  case Download(give: (String, FileContent) => Either[FileSaveError, Unit])
}

object Backend {

  /** @param onEvent   gets a batch of events. It does not throw
    * @param onWake    handles the results of finished effects. It does not throw
    * @param onRequest gets a batch with a request that needs its answer now, for example the rows of a virtual list for
    *                  the frame that the backend draws. It calls `apply` before it returns. It does not throw
    */
  final case class Callbacks(onEvent: Array[Byte] => Unit, onWake: () => Unit, onRequest: Array[Byte] => Unit)
}

/** Why a function of a [[Backend]] did not complete. */
enum BackendError derives Eq, Show {

  /** The other side stopped a panic. */
  case Panicked

  /** The callbacks were not set before the start. */
  case CallbacksNotSet

  /** An argument is not valid. */
  case InvalidArgument

  /** The backend could not open a window. The event `StartFailed` has the reason. */
  case WindowNotOpened

  /** `start` was called before. */
  case AlreadyStarted

  /** `apply` was called when no app runs on the calling thread. */
  case NotRunning

  /** A batch of commands was not valid, so nothing changed. */
  case BatchRejected(reason: String)

  /** A status that this version does not know. */
  case UnknownStatus(status: Int)

  /** The browser could not load the module of the backend. */
  case NotLoaded(reason: String)

  /** A call ended with an exception that is not a Rust panic. Only the browser has it. */
  case UnexpectedException(reason: String)
}
object BackendError {

  extension (backendError: BackendError) {
    def message: String = backendError match {
      case BackendError.Panicked => "The backend stopped a panic"
      case BackendError.CallbacksNotSet => "The callbacks were not set before the start of the backend"
      case BackendError.InvalidArgument => "An argument of a backend function is not valid"
      case BackendError.WindowNotOpened => "The backend could not open the window"
      case BackendError.AlreadyStarted => "The backend was started before"
      case BackendError.NotRunning => "No app runs on this thread"
      case BackendError.BatchRejected(reason) => s"The backend rejected a batch of commands: $reason"
      case BackendError.UnknownStatus(status) => s"The backend returned the unknown status ${status.show}"
      case BackendError.NotLoaded(reason) => s"The browser could not load the backend: $reason"
      case BackendError.UnexpectedException(reason) => s"A call of the backend ended with an exception: $reason"
    }
  }
}
