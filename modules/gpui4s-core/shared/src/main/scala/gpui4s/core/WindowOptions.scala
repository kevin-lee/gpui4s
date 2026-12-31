package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}

/** How a new window looks. The size is the size of the window content.
  *
  * The size and the smallest size count only when the window opens, because a person can change the size later. The
  * title of an extra window ([[AppWindow]]) can change at each time.
  *
  * @param minimum a person cannot make the window smaller. `None` means that there is no limit
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class WindowOptions(title: String, width: Pixels, height: Pixels, minimum: Option[WindowSize])
    derives Eq,
      Show
object WindowOptions {

  private val DefaultWidth: Pixels  = Pixels(900f)
  private val DefaultHeight: Pixels = Pixels(750f)

  /** A window with no smallest size. */
  def apply(title: String, width: Pixels, height: Pixels): WindowOptions =
    WindowOptions(title, width, height, none[WindowSize])

  /** A window of 900 x 750 pixels. For a different size, use `WindowOptions(title, width, height)`. */
  def titled(title: String): WindowOptions = WindowOptions(title, DefaultWidth, DefaultHeight)

  extension (options: WindowOptions) {

    /** A person cannot make the window smaller than this. A browser ignores it. */
    def minSize(width: Pixels, height: Pixels): WindowOptions =
      options.copy(minimum = WindowSize(width, height).some)
  }
}

/** The size of the content of a window. */
final case class WindowSize(width: Pixels, height: Pixels) derives Eq, Show
