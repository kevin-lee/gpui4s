package gpui4s.core

import refined4s.*
import refined4s.modules.cats.derivation.*
import refined4s.types.all.*

/* The number types of a style accept only finite numbers.
 * Not a Number (NaN) is not equal to itself, and its bits are not the same on each platform.
 */

/** A length in pixels.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
type Pixels = Pixels.Type
object Pixels extends InlinedNumericMinMax[Float], CatsEqShow[Float] {
  override inline def minValue: Float = Float.MinValue
  override inline def maxValue: Float = Float.MaxValue
}

/** A length that is relative to the font size of the root element. */
type Rems = Rems.Type
object Rems extends InlinedNumericMinMax[Float], CatsEqShow[Float] {
  override inline def minValue: Float = Float.MinValue
  override inline def maxValue: Float = Float.MaxValue
}

/** A part of the size of the parent. 1 is the full size. */
type Fraction = Fraction.Type
object Fraction extends InlinedNumericMinMax[Float], CatsEqShow[Float] {
  override inline def minValue: Float = Float.MinValue
  override inline def maxValue: Float = Float.MaxValue
}

/** How much an item of a flex container grows or shrinks, relative to the other items.
  *
  * It is not an `InlinedNumericMinMax`, because that type compares with `Ordering[Float]`,
  * where -0.0 is less than 0.0. The Rust side accepts -0.0.
  */
type FlexFactor = FlexFactor.Type
object FlexFactor extends Refined[Float], CatsEqShow[Float] {
  override inline def invalidReason(a: Float): String = expectedMessage("a finite number that is 0 or more")
  override inline def predicate(a: Float): Boolean    = a >= 0f && a <= Float.MaxValue
}

/** How much of an element shows. 0 is invisible, and 1 is opaque.
  *
  * It is not an `InlinedNumericMinMax` for the same reason as [[FlexFactor]].
  */
type Opacity = Opacity.Type
object Opacity extends Refined[Float], CatsEqShow[Float] {
  override inline def invalidReason(a: Float): String = expectedMessage("a number from 0 to 1")
  override inline def predicate(a: Float): Boolean    = a >= 0f && a <= 1f
}

/** A number of text lines, which a mouse wheel scrolls. */
type Lines = Lines.Type
object Lines extends InlinedNumericMinMax[Float], CatsEqShow[Float] {
  override inline def minValue: Float = Float.MinValue
  override inline def maxValue: Float = Float.MaxValue
}

extension (number: Int) {

  /** A length in pixels. Each `Int` gives a finite number, so it cannot fail.
    * For a number with a fraction, use `Pixels(1.5f)`, or `Pixels.from` for a calculated number.
    */
  def px: Pixels = Pixels.unsafeFrom(number.toFloat)

  /** A length that is relative to the font size of the root element. */
  def rems: Rems = Rems.unsafeFrom(number.toFloat)
}
