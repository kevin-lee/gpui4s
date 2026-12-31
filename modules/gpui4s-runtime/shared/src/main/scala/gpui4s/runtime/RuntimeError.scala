package gpui4s.runtime

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.core.{FocusHandle, ImageSource, Key, PlatformFeature}
import gpui4s.protocol.*

/** The function of an app that threw an exception. */
enum AppFunction derives Eq, Show {
  case Handler
  case Update
  case View

  /** The function that gives the key bindings. */
  case KeyBindings

  /** The function that gives the menus of the platform. */
  case Menus

  /** The function that gives the extra windows, or a memo in one of them. */
  case Windows

  /** The function that `Cmd.attempt` gets. */
  case AttemptToMsg

  /** The function that `Cmd.readClipboard` gets. */
  case ReadClipboardToMsg

  /** The function that `Cmd.openFiles`, `Cmd.openFolders` or `Cmd.chooseSavePath` gets. */
  case FileDialogToMsg

  /** The function that `Cmd.readFile`, `Cmd.readFileUpTo` or `Cmd.readFilePart` gets. */
  case ReadFileToMsg

  /** The function that `Cmd.saveFile` gets. */
  case SaveFileToMsg
}

/** Why an app did not start.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum StartError {

  /** The backend has a different version of the protocol. */
  case WrongProtocolVersion(expected: Int, found: Int)

  /** `view` threw an exception for the first model. */
  case ViewFailed(cause: Throwable)

  case BackendFailed(error: BackendError)

  /** The backend started, but it has nothing to show. */
  case StartFailed(failure: StartFailure)
}
object StartError {

  /* An exception has no `Eq`. It is equal only to itself. */
  given startErrorEq: Eq[StartError]     = Eq.fromUniversalEquals
  given startErrorShow: Show[StartError] = Show.show(_.message)

  extension (startError: StartError) {
    def message: String = startError match {
      case StartError.WrongProtocolVersion(expected, found) =>
        s"The backend has the protocol version ${found.show}, but the runtime needs ${expected.show}"
      case StartError.ViewFailed(cause) => s"The view function failed for the first model: ${cause.toString}"
      case StartError.BackendFailed(error) => error.message
      case StartError.StartFailed(failure) => startFailureMessage(failure)
    }
  }

  private[runtime] def startFailureMessage(failure: StartFailure): String = failure match {
    case StartFailure.WindowNotOpened(id, message) => s"The window ${id.show} did not open: $message"
    case StartFailure.FontNotLoaded(message) => s"The font did not load: $message"
  }
}

/** A problem that occurred while the app runs. Only `BatchRejected` and `StartFailed` end the updates.
  * After each other problem, the app continues.
  */
enum RuntimeError {

  /** A batch of events could not be read, so its events are lost. */
  case EventsNotDecoded(error: ProtocolError)

  /** The backend sent messages that this version does not know. The other messages of the batch are handled. */
  case MessagesSkipped(codes: List[Int])

  /** An event came for a node that has no handler now, for example because the node was removed. */
  case HandlerNotFound(node: NodeId)

  /** An event came for a window that the runtime did not open. */
  case UnknownWindow(id: WindowId)

  /** The backend answered a question that the runtime did not ask, or answered it 2 times. */
  case UnknownRequest(id: RequestId)

  /** The backend started, but it has nothing to show. */
  case StartFailed(failure: StartFailure)

  /** The backend did not accept a batch of commands, so its tree is not the tree of the runtime any more. */
  case BatchRejected(error: BackendError)

  /** A function of the app threw an exception. */
  case AppFailed(function: AppFunction, cause: Throwable)

  /** 2 or more children of the node `parent` have the same key. The first one keeps it, and the others match by their
    * position. The runtime reports it when the duplicate appears, and not again while it stays.
    */
  case DuplicateKey(parent: NodeId, key: Key)

  /** `Cmd.focus` got a handle that no element has, for example because `view` does not show the element now. */
  case FocusTargetNotFound(handle: FocusHandle)

  /** `Cmd.bringToFront` got a key that no window in the list of the app has. */
  case WindowNotFound(key: Key)

  /** An extra window did not open. The app also gets the `onClose` message of the window. */
  case WindowNotOpened(key: Key, message: String)

  /** 2 or more extra windows have the same key. Only the first one opens. The runtime reports it when the duplicate
    * appears, and not again while it stays.
    */
  case DuplicateWindow(key: Key)

  /** A person dropped an element on another one, and both have a `DragType` with this name, but not the same object. Make
    * one `val` for each kind, and use it on both sides.
    */
  case DragTypesDiffer(name: String)

  /** An image cannot show, for example because its bytes are broken or its address does not answer. Its elements stay
    * empty. It comes one time, and again only when the image went away and came back.
    */
  case ImageFailed(source: ImageSource, message: String)

  /** The platform does not have this feature, for example a browser. It comes one time, when the app first uses the
    * feature.
    */
  case NotSupported(feature: PlatformFeature)

  /** An effect of `Cmd.effect` failed. */
  case EffectFailed(cause: Throwable)
}
object RuntimeError {

  /* An exception has no `Eq`. It is equal only to itself. */
  given runtimeErrorEq: Eq[RuntimeError]     = Eq.fromUniversalEquals
  given runtimeErrorShow: Show[RuntimeError] = Show.show(_.message)

  extension (runtimeError: RuntimeError) {
    def message: String = runtimeError match {
      case RuntimeError.EventsNotDecoded(error) => s"A batch of events is not valid: ${error.message}"
      case RuntimeError.MessagesSkipped(codes) =>
        s"The runtime does not know the events with these codes: ${codes.mkString_(", ")}"
      case RuntimeError.HandlerNotFound(node) => s"The node ${node.show} has no handler for an event"
      case RuntimeError.UnknownWindow(id) => s"An event has the unknown window ${id.show}"
      case RuntimeError.UnknownRequest(id) => s"An answer has the unknown request ${id.show}"
      case RuntimeError.StartFailed(failure) => StartError.startFailureMessage(failure)
      case RuntimeError.BatchRejected(error) => error.message
      case RuntimeError.AppFailed(function, cause) => s"${function.show} of the app failed: ${cause.toString}"
      case RuntimeError.DuplicateKey(parent, key) =>
        s"2 or more children of the node ${parent.show} have the key ${key.show}. Only the first one keeps it"
      case RuntimeError.FocusTargetNotFound(handle) =>
        s"No element has the focus handle ${handle.key.show}, so the focus does not change"
      case RuntimeError.DragTypesDiffer(name) =>
        s"The dragged element and its target have 2 different DragTypes with the name $name, so nothing gets the drop"
      case RuntimeError.ImageFailed(ImageSource.Bytes(format, bytes), message) =>
        s"The ${format.show} image with ${bytes.length.show} bytes cannot show: $message"
      case RuntimeError.ImageFailed(ImageSource.Uri(address), message) =>
        s"The image $address cannot show: $message"
      case RuntimeError.NotSupported(PlatformFeature.Menus) =>
        "This platform has no menu bar, so the menus of the app do not show"
      case RuntimeError.NotSupported(PlatformFeature.MoreWindows) =>
        "This platform allows only 1 window, so the extra windows of the app do not open"
      case RuntimeError.WindowNotFound(key) => s"No window has the key ${key.show}, so none comes to the front"
      case RuntimeError.WindowNotOpened(key, message) => s"The window with the key ${key.show} did not open: $message"
      case RuntimeError.DuplicateWindow(key) =>
        s"2 or more windows have the key ${key.show}. Only the first one opens"
      case RuntimeError.EffectFailed(cause) => s"An effect failed: ${cause.toString}"
    }
  }
}
