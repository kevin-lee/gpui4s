package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** What a person gets when the app must close while work with `askBeforeClose` runs.
  *
  * The system dialog has 2 buttons. A browser shows its own text for a closed tab, and ignores this one.
  *
  * @param message   the question in one short sentence
  * @param detail    a smaller text under the message, which says what the 2 buttons do
  * @param waitLabel the button that keeps the app open until the work is done. The Return key selects it on macOS
  * @param quitLabel the button that ends the app at once
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class CloseQuestion(message: String, detail: String, waitLabel: String, quitLabel: String) derives Eq, Show
object CloseQuestion {

  /** The question in English. */
  val default: CloseQuestion = CloseQuestion(
    message = "Work is still in progress",
    detail = "If you quit now, you can lose the work that is not done. " +
      "If you wait, the app closes when the work is done.",
    waitLabel = "Wait",
    quitLabel = "Quit Now",
  )
}
