package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** Something that not each platform has, and that an app only describes. So no command can give the error.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
enum PlatformFeature derives Eq, Show {

  /** The menu bar of the platform. */
  case Menus

  /** Files that a person drags into the window from another app. */
  case OutsideFiles
}
