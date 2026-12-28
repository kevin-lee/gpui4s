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
object Color {

  /** An opaque color from the lowest 24 bits of `hex`, for example `Color.rgb(0x2e7d32)`. */
  def rgb(hex: Int): Color = rgba((hex << 8) | 0xff)

  /** A color from 32 bits: red, green, blue and alpha, for example `Color.rgba(0x2e7d3280)`. */
  def rgba(hex: Int): Color =
    Color(channel(hex >>> 24), channel(hex >>> 16), channel(hex >>> 8), channel(hex))

  /** Takes the lowest 8 bits. `unsafeFrom` cannot throw for them. */
  private def channel(bits: Int): ColorChannel = ColorChannel.unsafeFrom(bits & 0xff)

}
