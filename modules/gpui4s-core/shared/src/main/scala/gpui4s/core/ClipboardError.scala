package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** Why an app cannot read the clipboard. It occurs only in a browser.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
enum ClipboardError derives Eq, Show {

  /** The page has no clipboard, for example because it does not use HTTPS. */
  case Unavailable

  /** The browser or the person refused. `reason` is the text of the browser. */
  case Denied(reason: String)
}
