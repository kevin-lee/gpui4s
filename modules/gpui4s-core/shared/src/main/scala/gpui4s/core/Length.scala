package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** A length that does not depend on the size of the parent.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum AbsoluteLength derives Eq, Show {
  case InPixels(pixels: Pixels)
  case InRems(rems: Rems)
}

/** A length that has a value: an absolute length, or a part of the size of the parent. */
enum DefiniteLength derives Eq, Show {
  case Absolute(length: AbsoluteLength)
  case Relative(fraction: Fraction)
}

/** A length that has a value, or that the layout calculates. */
enum Length derives Eq, Show {
  case Definite(length: DefiniteLength)
  case Auto
}
