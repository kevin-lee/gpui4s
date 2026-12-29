package gpui4s.core

import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object UnitsSpec extends Properties {

  override def tests: List[Test] = List(
    property("Pixels, Rems and Fraction accept each finite number and keep its bits", testFinite),
    example("no number type accepts NaN or infinity", testNotFinite),
    property("FlexFactor accepts only the finite numbers that are 0 or more", testFlexFactor),
    example("FlexFactor accepts -0.0, as the Rust side does", testFlexFactorNegativeZero),
    property("Opacity accepts exactly the numbers from 0 to 1", testOpacity),
    property("ColorChannel accepts only the numbers from 0 to 255", testColorChannel),
    example("a literal that is not in the range does not compile", testLiterals),
  )

  private def bits(value: Float): Int = java.lang.Float.floatToRawIntBits(value)

  private def genFinite: Gen[Float] =
    Gen.frequency1(
      8 -> Gen
        .int(Range.linearFrom(0, Int.MinValue, Int.MaxValue))
        .map(java.lang.Float.intBitsToFloat)
        .map(value => if (value.isNaN || value.isInfinite) 1f else value),
      1 -> Gen.element1(0f, -0f, Float.MaxValue, Float.MinValue, Float.MinPositiveValue),
    )

  def testFinite: Property =
    for {
      value <- genFinite.log("value")
    } yield Result.all(
      List(
        Pixels.from(value).map(pixels => bits(pixels.value)) ==== Right(bits(value)),
        Rems.from(value).map(rems => bits(rems.value)) ==== Right(bits(value)),
        Fraction.from(value).map(fraction => bits(fraction.value)) ==== Right(bits(value)),
      )
    )

  def testNotFinite: Result =
    Result.all(
      List(Float.NaN, Float.PositiveInfinity, Float.NegativeInfinity).flatMap { value =>
        List(
          Result.assert(Pixels.from(value).isLeft).log("Pixels"),
          Result.assert(Rems.from(value).isLeft).log("Rems"),
          Result.assert(Fraction.from(value).isLeft).log("Fraction"),
          Result.assert(FlexFactor.from(value).isLeft).log("FlexFactor"),
          Result.assert(Opacity.from(value).isLeft).log("Opacity"),
          Result.assert(Lines.from(value).isLeft).log("Lines"),
        )
      }
    )

  def testFlexFactor: Property =
    for {
      value <- genFinite.log("value")
    } yield FlexFactor.from(value).toOption.map(_.value) ==== Option.when(value >= 0f)(value)

  def testFlexFactorNegativeZero: Result =
    Result.all(
      List(
        FlexFactor.from(-0f).map(factor => bits(factor.value)) ==== Right(bits(-0f)),
        Opacity.from(-0f).map(opacity => bits(opacity.value)) ==== Right(bits(-0f)),
      )
    )

  def testOpacity: Property =
    for {
      value <- Gen.double(Range.linearFracFrom(0d, -1d, 2d)).map(_.toFloat).log("value")
    } yield Result.all(
      List(
        Opacity.from(value).toOption.map(_.value) ==== Option.when(value >= 0f && value <= 1f)(value),
        Opacity(0f).value ==== 0f,
        Opacity(1f).value ==== 1f,
        Result.assert(!scala.compiletime.testing.typeChecks("Opacity(1.1f)")).log("Opacity(1.1f)"),
      )
    )

  def testColorChannel: Property =
    for {
      value <- Gen.int(Range.linearFrom(0, -300, 600)).log("value")
    } yield ColorChannel.from(value).toOption.map(_.value) ==== Option.when(value >= 0 && value <= 255)(value)

  def testLiterals: Result =
    Result.all(
      List(
        ColorChannel(255).value ==== 255,
        Pixels(-1.5f).value ==== -1.5f,
        FlexFactor(2f).value ==== 2f,
        Result.assert(!scala.compiletime.testing.typeChecks("ColorChannel(256)")).log("ColorChannel(256)"),
        Result.assert(!scala.compiletime.testing.typeChecks("FlexFactor(-1f)")).log("FlexFactor(-1f)"),
      )
    )

}
