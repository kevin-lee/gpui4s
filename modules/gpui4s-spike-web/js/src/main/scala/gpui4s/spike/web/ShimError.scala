package gpui4s.spike.web

import cats.Eq
import cats.syntax.all.*

/** Why a function of the web shim did not complete.
  * The cases with a status are the status codes of `gpui4s-shim-web` (`rust/gpui4s-shim-web/src/boundary.rs`).
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum ShimError {

  /** A Rust panic occurred in this call or in an earlier call. Status 1. */
  case Panicked

  /** `setCallbacks` was not called first. Status 2. */
  case CallbacksNotSet

  /** An argument is not valid. Status 3. */
  case InvalidArgument

  /** `start` was called before. Status 5. */
  case AlreadyStarted

  /** A status that this code does not know. */
  case UnknownStatus(status: Int)

  /** The browser could not load the module of the shim. */
  case NotLoaded(reason: String)

  /** The call ended with a JavaScript exception, for example because the shim is not loaded. */
  case UnexpectedException(reason: String)
}
object ShimError {

  given shimErrorEq: Eq[ShimError] = Eq.fromUniversalEquals

  /** Reads the status that a function of the shim returned. Status 0 means that the function completed. */
  def fromStatus(status: Int): Either[ShimError, Unit] = status match {
    case 0 => ().asRight[ShimError]
    case 1 => ShimError.Panicked.asLeft[Unit]
    case 2 => ShimError.CallbacksNotSet.asLeft[Unit]
    case 3 => ShimError.InvalidArgument.asLeft[Unit]
    case 5 => ShimError.AlreadyStarted.asLeft[Unit]
    case unknown => ShimError.UnknownStatus(unknown).asLeft[Unit]
  }

  extension (shimError: ShimError) {

    def message: String = shimError match {
      case ShimError.Panicked =>
        "The shim had a Rust panic and does not work until the page loads again. The browser console has the message."
      case ShimError.CallbacksNotSet =>
        "setCallbacks was not called before start."
      case ShimError.InvalidArgument =>
        "An argument of the shim function is not valid."
      case ShimError.AlreadyStarted =>
        "The shim was started before."
      case ShimError.UnknownStatus(status) =>
        s"The shim returned the unknown status ${status.show}."
      case ShimError.NotLoaded(reason) =>
        s"The browser could not load the shim: $reason"
      case ShimError.UnexpectedException(reason) =>
        s"The call of the shim ended with an exception: $reason"
    }
  }

}
