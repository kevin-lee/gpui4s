package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** How a new window looks. The size is the size of the window content.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class WindowOptions(title: String, width: Pixels, height: Pixels) derives Eq, Show
