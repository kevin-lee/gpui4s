package gpui4s.runtime

import cats.syntax.all.*

/** The status codes of `gpui4s-shim-c` (`rust/gpui4s-shim-c/src/lib.rs`) and `gpui4s-shim-web`
  * (`rust/gpui4s-shim-web/src/boundary.rs`). They are the same.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[gpui4s] object ShimStatus {

  /** @param lastError reads the text of the last rejected batch. It runs only when the status needs it */
  def toResult(status: Int)(lastError: => String): Either[BackendError, Unit] = status match {
    case 0 => ().asRight
    case 1 => BackendError.Panicked.asLeft
    case 2 => BackendError.CallbacksNotSet.asLeft
    case 3 => BackendError.InvalidArgument.asLeft
    case 4 => BackendError.WindowNotOpened.asLeft
    case 5 => BackendError.AlreadyStarted.asLeft
    case 6 => BackendError.BatchRejected(lastError).asLeft
    case 7 => BackendError.NotRunning.asLeft
    case unknown => BackendError.UnknownStatus(unknown).asLeft
  }

}
