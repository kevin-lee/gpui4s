package gpui4s.core

import cats.syntax.all.*
import hedgehog.*

/** Generators for the types of `gpui4s-core`. The tests of the other modules use them too.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object CoreGens {

  def genFinite: Gen[Float] =
    Gen.frequency1(
      8 -> Gen
        .int(Range.linearFrom(0, Int.MinValue, Int.MaxValue))
        .map(java.lang.Float.intBitsToFloat)
        .map(value => if (value.isNaN || value.isInfinite) 1f else value),
      1 -> Gen.element1(0f, -0f, Float.MaxValue, Float.MinValue, Float.MinPositiveValue),
    )

  def genPixels: Gen[Pixels]        = genFinite.map(Pixels.unsafeFrom)
  def genFactor: Gen[FlexFactor]    = genFinite.map(value => FlexFactor.unsafeFrom(Math.abs(value)))
  def genFraction: Gen[Fraction]    = genFinite.map(Fraction.unsafeFrom)
  def genChannel: Gen[ColorChannel] = Gen.int(Range.linear(0, 255)).map(ColorChannel.unsafeFrom)

  /** Text with characters of 1 to 4 bytes in UTF-8. */
  def genText: Gen[String] =
    Gen
      .list(
        Gen.choice1(
          Gen.unicode.map(_.toString),
          Gen.alphaNum.map(_.toString),
          Gen.element1("\u0000", "é", "한", "😀"),
        ),
        Range.linear(0, 20),
      )
      .map(_.mkString)

  def genColor: Gen[Color] =
    for {
      red   <- genChannel
      green <- genChannel
      blue  <- genChannel
      alpha <- genChannel
    } yield Color(red, green, blue, alpha)

  def genAbsoluteLength: Gen[AbsoluteLength] =
    Gen.choice1(
      genPixels.map(AbsoluteLength.InPixels(_)),
      genFinite.map(value => AbsoluteLength.InRems(Rems.unsafeFrom(value))),
    )

  def genDefiniteLength: Gen[DefiniteLength] =
    Gen.choice1(
      genAbsoluteLength.map(DefiniteLength.Absolute(_)),
      genFraction.map(DefiniteLength.Relative(_)),
    )

  def genLength: Gen[Length] =
    Gen.frequency1(
      4 -> genDefiniteLength.map(Length.Definite(_)),
      1 -> Gen.constant(Length.Auto),
    )

  def genOf[A](values: Array[A]): Gen[A] =
    Gen.elementUnsafe(values.toList)

  def genClickEvent: Gen[ClickEvent] =
    for {
      source    <- genOf(ClickSource.values)
      x         <- genPixels
      y         <- genPixels
      modifiers <- Gen.list(genOf(ModifierKey.values), Range.linear(0, 5))
      count     <- Gen.int(Range.linear(0, Int.MaxValue)).map(ClickCount.unsafeFrom)
    } yield ClickEvent(source, Position(x, y), modifiers.toSet, count)

  /** Sets one property to a random value. There is one generator for each field of [[Style]]. */
  val genSetters: List[Gen[Style => Style]] = List(
    genOf(Display.values).map(value => style => style.copy(display = value.some)),
    genOf(FlexDirection.values).map(value => style => style.copy(flexDirection = value.some)),
    genOf(FlexWrap.values).map(value => style => style.copy(flexWrapValue = value.some)),
    genFactor.map(value => style => style.copy(flexGrowValue = value.some)),
    genFactor.map(value => style => style.copy(flexShrinkValue = value.some)),
    genLength.map(value => style => style.copy(flexBasisValue = value.some)),
    genOf(AlignItems.values).map(value => style => style.copy(alignItems = value.some)),
    genOf(AlignItems.values).map(value => style => style.copy(alignSelf = value.some)),
    genOf(AlignContent.values).map(value => style => style.copy(alignContent = value.some)),
    genOf(AlignContent.values).map(value => style => style.copy(justifyContent = value.some)),
    genLength.map(value => style => style.copy(width = value.some)),
    genLength.map(value => style => style.copy(height = value.some)),
    genLength.map(value => style => style.copy(minWidth = value.some)),
    genLength.map(value => style => style.copy(minHeight = value.some)),
    genLength.map(value => style => style.copy(maxWidth = value.some)),
    genLength.map(value => style => style.copy(maxHeight = value.some)),
    genDefiniteLength.map(value => style => style.copy(paddingTop = value.some)),
    genDefiniteLength.map(value => style => style.copy(paddingRight = value.some)),
    genDefiniteLength.map(value => style => style.copy(paddingBottom = value.some)),
    genDefiniteLength.map(value => style => style.copy(paddingLeft = value.some)),
    genLength.map(value => style => style.copy(marginTop = value.some)),
    genLength.map(value => style => style.copy(marginRight = value.some)),
    genLength.map(value => style => style.copy(marginBottom = value.some)),
    genLength.map(value => style => style.copy(marginLeft = value.some)),
    genDefiniteLength.map(value => style => style.copy(columnGap = value.some)),
    genDefiniteLength.map(value => style => style.copy(rowGap = value.some)),
    genAbsoluteLength.map(value => style => style.copy(borderTopWidth = value.some)),
    genAbsoluteLength.map(value => style => style.copy(borderRightWidth = value.some)),
    genAbsoluteLength.map(value => style => style.copy(borderBottomWidth = value.some)),
    genAbsoluteLength.map(value => style => style.copy(borderLeftWidth = value.some)),
    genAbsoluteLength.map(value => style => style.copy(topLeftRadius = value.some)),
    genAbsoluteLength.map(value => style => style.copy(topRightRadius = value.some)),
    genAbsoluteLength.map(value => style => style.copy(bottomRightRadius = value.some)),
    genAbsoluteLength.map(value => style => style.copy(bottomLeftRadius = value.some)),
    genColor.map(value => style => style.copy(background = value.some)),
    genColor.map(value => style => style.copy(borderColorValue = value.some)),
    genColor.map(value => style => style.copy(textColorValue = value.some)),
    genAbsoluteLength.map(value => style => style.copy(textSizeValue = value.some)),
  )

  /** Different styles often set the same property, because half of the styles use only the first properties. */
  def genStyle: Gen[Style] =
    for {
      count   <- Gen.element1(4, genSetters.length)
      setters <- Gen.list(Gen.elementUnsafe(genSetters.take(count)).flatMap(identity), Range.linear(0, 8))
    } yield setters.foldLeft(Style.empty)((style, set) => set(style))

  /** A style with a value for each property. */
  def genFullStyle: Gen[Style] =
    genSetters.foldLeft(Gen.constant(Style.empty)) { (genStyle, genSetter) =>
      for {
        style <- genStyle
        set   <- genSetter
      } yield set(style)
    }

  /** Handlers that always give a message, that use the event, or that give no message. */
  def genHandler: Gen[ClickEvent => Option[Int]] =
    for {
      n       <- Gen.int(Range.linear(0, 100))
      handler <- Gen.element1[ClickEvent => Option[Int]](
                   _ => n.some,
                   event => (n + event.count.value % 100).some,
                   event => Option.when(event.source === ClickSource.Mouse)(n),
                 )
    } yield handler

  /** An element with at most `depth` levels of children. */
  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  def genElement(depth: Int): Gen[Element[Int]] = {
    val genText: Gen[Element[Int]] = Gen.string(Gen.alphaNum, Range.linear(0, 5)).map(text)
    if (depth <= 0)
      genText
    else
      Gen.frequency1(
        2 -> genText,
        5 -> genDiv(depth),
        1 -> (for {
          element <- genElement(depth - 1)
          n       <- Gen.int(Range.linear(1, 10))
        } yield element.map(_ + n)),
      )
  }

  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  def genDiv(depth: Int): Gen[Element[Int]] =
    for {
      style    <- genStyle
      handler  <- genHandler.option
      children <- Gen.list(genElement(depth - 1), Range.linear(0, 4))
    } yield Element.Div(style, handler, children)

}
