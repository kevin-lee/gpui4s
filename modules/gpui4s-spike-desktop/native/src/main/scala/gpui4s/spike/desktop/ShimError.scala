package gpui4s.spike.desktop

import cats.Eq
import cats.syntax.all.*

/** Why a function of the shim did not complete.
  * Each case is one status code of `gpui4s-shim-c` (`rust/gpui4s-shim-c/src/lib.rs`).
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
enum ShimError {

  /** The shim caught a Rust panic. Status 1. */
  case Panicked

  /** The calling thread did not set the callbacks first. Status 2. */
  case CallbacksNotSet

  /** An argument is not valid. Status 3. */
  case InvalidArgument

  /** GPUI could not open the window. Status 4. */
  case WindowNotOpened

  /** A status that this code does not know. */
  case UnknownStatus(status: Int)
}
object ShimError {

  given shimErrorEq: Eq[ShimError] = Eq.fromUniversalEquals

  /** Reads the status that a function of the shim returned. Status 0 means that the function completed. */
  def fromStatus(status: Int): Either[ShimError, Unit] = status match {
    case 0 => ().asRight[ShimError]
    case 1 => ShimError.Panicked.asLeft[Unit]
    case 2 => ShimError.CallbacksNotSet.asLeft[Unit]
    case 3 => ShimError.InvalidArgument.asLeft[Unit]
    case 4 => ShimError.WindowNotOpened.asLeft[Unit]
    case unknown => ShimError.UnknownStatus(unknown).asLeft[Unit]
  }

  extension (shimError: ShimError) {

    def message: String = shimError match {
      case ShimError.Panicked =>
        "The shim caught a Rust panic. The message of the panic is on the standard error stream."
      case ShimError.CallbacksNotSet =>
        "This thread did not call g4s_set_callbacks before it called the shim."
      case ShimError.InvalidArgument =>
        "An argument of the shim function is not valid."
      case ShimError.WindowNotOpened =>
        "GPUI could not open the window."
      case ShimError.UnknownStatus(status) =>
        s"The shim returned the unknown status ${status.show}."
    }
  }

}
