package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** How a new window looks. The size is the size of the window content.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class WindowOptions(title: String, width: Pixels, height: Pixels) derives Eq, Show
object WindowOptions {

  private val DefaultWidth: Pixels  = Pixels(900f)
  private val DefaultHeight: Pixels = Pixels(750f)

  /** A window of 900 x 750 pixels. For a different size, use `WindowOptions(title, width, height)`. */
  def titled(title: String): WindowOptions = WindowOptions(title, DefaultWidth, DefaultHeight)
}
