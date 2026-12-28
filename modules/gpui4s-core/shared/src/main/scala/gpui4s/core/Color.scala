package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}
import refined4s.modules.cats.derivation.*
import refined4s.types.all.*

/** One channel of a color, from 0 to 255.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
type ColorChannel = ColorChannel.Type
object ColorChannel extends InlinedNumericMinMax[Int], CatsEqShow[Int] {
  override inline def minValue: Int = 0
  override inline def maxValue: Int = 255
}

/** A color with 8 bits for each channel. An `alpha` of 255 is opaque. */
final case class Color(red: ColorChannel, green: ColorChannel, blue: ColorChannel, alpha: ColorChannel) derives Eq, Show
