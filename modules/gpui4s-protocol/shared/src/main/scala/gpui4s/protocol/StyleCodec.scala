package gpui4s.protocol

import gpui4s.core.*

/** The bytes of a style property: the code of its name, and its value.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[protocol] object StyleCodec {

  /** The fewest bytes that a property can have: its name and a value of 1 byte. */
  val MinPropertySize: Int = 2

  /** The first byte of a length. It says what the number after it is. */
  private object LengthUnit {
    val Pixels: Int   = 0
    val Rems: Int     = 1
    val Fraction: Int = 2

    /** No number follows. */
    val Auto: Int = 3
  }

  def writeAbsoluteLength(writer: ByteWriter, length: AbsoluteLength): Unit = length match {
    case AbsoluteLength.InPixels(pixels) =>
      writer.u8(LengthUnit.Pixels)
      writer.f32(pixels.value)
    case AbsoluteLength.InRems(rems) =>
      writer.u8(LengthUnit.Rems)
      writer.f32(rems.value)
  }

  private def writeDefiniteLength(writer: ByteWriter, length: DefiniteLength): Unit = length match {
    case DefiniteLength.Absolute(absolute) => writeAbsoluteLength(writer, absolute)
    case DefiniteLength.Relative(fraction) =>
      writer.u8(LengthUnit.Fraction)
      writer.f32(fraction.value)
  }

  private def writeLength(writer: ByteWriter, length: Length): Unit = length match {
    case Length.Definite(definite) => writeDefiniteLength(writer, definite)
    case Length.Auto => writer.u8(LengthUnit.Auto)
  }

  def writePosition(writer: ByteWriter, position: Position): Unit = {
    writer.f32(position.x.value)
    writer.f32(position.y.value)
  }

  private def writeColor(writer: ByteWriter, color: Color): Unit = {
    writer.u8(color.red.value)
    writer.u8(color.green.value)
    writer.u8(color.blue.value)
    writer.u8(color.alpha.value)
  }

  def write(writer: ByteWriter, property: StyleProperty): Unit = {
    def name(propertyName: StylePropertyName): Unit = CodeTable.stylePropertyName.write(writer, propertyName)

    property match {
      case StyleProperty.Display(value) =>
        name(StylePropertyName.Display)
        CodeTable.display.write(writer, value)
      case StyleProperty.FlexDirection(value) =>
        name(StylePropertyName.FlexDirection)
        CodeTable.flexDirection.write(writer, value)
      case StyleProperty.FlexWrap(value) =>
        name(StylePropertyName.FlexWrap)
        CodeTable.flexWrap.write(writer, value)
      case StyleProperty.FlexGrow(value) =>
        name(StylePropertyName.FlexGrow)
        writer.f32(value.value)
      case StyleProperty.FlexShrink(value) =>
        name(StylePropertyName.FlexShrink)
        writer.f32(value.value)
      case StyleProperty.FlexBasis(value) =>
        name(StylePropertyName.FlexBasis)
        writeLength(writer, value)
      case StyleProperty.AlignItems(value) =>
        name(StylePropertyName.AlignItems)
        CodeTable.alignItems.write(writer, value)
      case StyleProperty.AlignSelf(value) =>
        name(StylePropertyName.AlignSelf)
        CodeTable.alignItems.write(writer, value)
      case StyleProperty.AlignContent(value) =>
        name(StylePropertyName.AlignContent)
        CodeTable.alignContent.write(writer, value)
      case StyleProperty.JustifyContent(value) =>
        name(StylePropertyName.JustifyContent)
        CodeTable.alignContent.write(writer, value)
      case StyleProperty.Width(value) =>
        name(StylePropertyName.Width)
        writeLength(writer, value)
      case StyleProperty.Height(value) =>
        name(StylePropertyName.Height)
        writeLength(writer, value)
      case StyleProperty.MinWidth(value) =>
        name(StylePropertyName.MinWidth)
        writeLength(writer, value)
      case StyleProperty.MinHeight(value) =>
        name(StylePropertyName.MinHeight)
        writeLength(writer, value)
      case StyleProperty.MaxWidth(value) =>
        name(StylePropertyName.MaxWidth)
        writeLength(writer, value)
      case StyleProperty.MaxHeight(value) =>
        name(StylePropertyName.MaxHeight)
        writeLength(writer, value)
      case StyleProperty.PaddingTop(value) =>
        name(StylePropertyName.PaddingTop)
        writeDefiniteLength(writer, value)
      case StyleProperty.PaddingRight(value) =>
        name(StylePropertyName.PaddingRight)
        writeDefiniteLength(writer, value)
      case StyleProperty.PaddingBottom(value) =>
        name(StylePropertyName.PaddingBottom)
        writeDefiniteLength(writer, value)
      case StyleProperty.PaddingLeft(value) =>
        name(StylePropertyName.PaddingLeft)
        writeDefiniteLength(writer, value)
      case StyleProperty.MarginTop(value) =>
        name(StylePropertyName.MarginTop)
        writeLength(writer, value)
      case StyleProperty.MarginRight(value) =>
        name(StylePropertyName.MarginRight)
        writeLength(writer, value)
      case StyleProperty.MarginBottom(value) =>
        name(StylePropertyName.MarginBottom)
        writeLength(writer, value)
      case StyleProperty.MarginLeft(value) =>
        name(StylePropertyName.MarginLeft)
        writeLength(writer, value)
      case StyleProperty.ColumnGap(value) =>
        name(StylePropertyName.ColumnGap)
        writeDefiniteLength(writer, value)
      case StyleProperty.RowGap(value) =>
        name(StylePropertyName.RowGap)
        writeDefiniteLength(writer, value)
      case StyleProperty.BorderTopWidth(value) =>
        name(StylePropertyName.BorderTopWidth)
        writeAbsoluteLength(writer, value)
      case StyleProperty.BorderRightWidth(value) =>
        name(StylePropertyName.BorderRightWidth)
        writeAbsoluteLength(writer, value)
      case StyleProperty.BorderBottomWidth(value) =>
        name(StylePropertyName.BorderBottomWidth)
        writeAbsoluteLength(writer, value)
      case StyleProperty.BorderLeftWidth(value) =>
        name(StylePropertyName.BorderLeftWidth)
        writeAbsoluteLength(writer, value)
      case StyleProperty.TopLeftRadius(value) =>
        name(StylePropertyName.TopLeftRadius)
        writeAbsoluteLength(writer, value)
      case StyleProperty.TopRightRadius(value) =>
        name(StylePropertyName.TopRightRadius)
        writeAbsoluteLength(writer, value)
      case StyleProperty.BottomRightRadius(value) =>
        name(StylePropertyName.BottomRightRadius)
        writeAbsoluteLength(writer, value)
      case StyleProperty.BottomLeftRadius(value) =>
        name(StylePropertyName.BottomLeftRadius)
        writeAbsoluteLength(writer, value)
      case StyleProperty.Background(value) =>
        name(StylePropertyName.Background)
        writeColor(writer, value)
      case StyleProperty.BorderColor(value) =>
        name(StylePropertyName.BorderColor)
        writeColor(writer, value)
      case StyleProperty.TextColor(value) =>
        name(StylePropertyName.TextColor)
        writeColor(writer, value)
      case StyleProperty.TextSize(value) =>
        name(StylePropertyName.TextSize)
        writeAbsoluteLength(writer, value)
      case StyleProperty.Opacity(value) =>
        name(StylePropertyName.Opacity)
        writer.f32(value.value)
      case StyleProperty.Cursor(value) =>
        name(StylePropertyName.Cursor)
        CodeTable.cursorStyle.write(writer, value)
      case StyleProperty.OverflowX(value) =>
        name(StylePropertyName.OverflowX)
        CodeTable.overflow.write(writer, value)
      case StyleProperty.OverflowY(value) =>
        name(StylePropertyName.OverflowY)
        CodeTable.overflow.write(writer, value)
    }
  }

  val pixels: Decoder[Pixels]             = Decoder.number(NumberKind.Pixels, Decoder.f32)(Pixels.from)
  private val rems: Decoder[Rems]         = Decoder.number(NumberKind.Rems, Decoder.f32)(Rems.from)
  private val fraction: Decoder[Fraction] = Decoder.number(NumberKind.Fraction, Decoder.f32)(Fraction.from)
  private val factor: Decoder[FlexFactor] = Decoder.number(NumberKind.FlexFactor, Decoder.f32)(FlexFactor.from)

  private val opacity: Decoder[Opacity] = Decoder.number(NumberKind.Opacity, Decoder.f32)(Opacity.from)

  val position: Decoder[Position] =
    for {
      x <- pixels
      y <- pixels
    } yield Position(x, y)

  /* Each type accepts its own units and gives the other units to the type inside it.
   * So the unit is already read, and `at` is the position of the unit.
   */

  private def absoluteWithUnit(unit: Int, at: Int): Decoder[AbsoluteLength] = unit match {
    case LengthUnit.Pixels => pixels.map(AbsoluteLength.InPixels(_))
    case LengthUnit.Rems => rems.map(AbsoluteLength.InRems(_))
    case unknown => Decoder.fail(ProtocolError.UnknownCode(CodeKind.LengthUnit, unknown.toLong, at))
  }

  private def definiteWithUnit(unit: Int, at: Int): Decoder[DefiniteLength] = unit match {
    case LengthUnit.Fraction => fraction.map(DefiniteLength.Relative(_))
    case other => absoluteWithUnit(other, at).map(DefiniteLength.Absolute(_))
  }

  private def lengthWithUnit(unit: Int, at: Int): Decoder[Length] = unit match {
    case LengthUnit.Auto => Decoder.pure(Length.Auto)
    case other => definiteWithUnit(other, at).map(Length.Definite(_))
  }

  private def withUnit[A](decoder: (Int, Int) => Decoder[A]): Decoder[A] =
    for {
      at     <- Decoder.position
      unit   <- Decoder.u8
      length <- decoder(unit, at)
    } yield length

  val absoluteLength: Decoder[AbsoluteLength]         = withUnit(absoluteWithUnit)
  private val definiteLength: Decoder[DefiniteLength] = withUnit(definiteWithUnit)
  private val length: Decoder[Length]                 = withUnit(lengthWithUnit)

  /** `unsafeFrom` does not throw here, because each byte is a number from 0 to 255. */
  private val channel: Decoder[ColorChannel] = Decoder.u8.map(ColorChannel.unsafeFrom)

  private val color: Decoder[Color] =
    for {
      red   <- channel
      green <- channel
      blue  <- channel
      alpha <- channel
    } yield Color(red, green, blue, alpha)

  val decoder: Decoder[StyleProperty] =
    CodeTable.stylePropertyName.decoder.flatMap {
      case StylePropertyName.Display => CodeTable.display.decoder.map(StyleProperty.Display(_))
      case StylePropertyName.FlexDirection => CodeTable.flexDirection.decoder.map(StyleProperty.FlexDirection(_))
      case StylePropertyName.FlexWrap => CodeTable.flexWrap.decoder.map(StyleProperty.FlexWrap(_))
      case StylePropertyName.FlexGrow => factor.map(StyleProperty.FlexGrow(_))
      case StylePropertyName.FlexShrink => factor.map(StyleProperty.FlexShrink(_))
      case StylePropertyName.FlexBasis => length.map(StyleProperty.FlexBasis(_))
      case StylePropertyName.AlignItems => CodeTable.alignItems.decoder.map(StyleProperty.AlignItems(_))
      case StylePropertyName.AlignSelf => CodeTable.alignItems.decoder.map(StyleProperty.AlignSelf(_))
      case StylePropertyName.AlignContent => CodeTable.alignContent.decoder.map(StyleProperty.AlignContent(_))
      case StylePropertyName.JustifyContent => CodeTable.alignContent.decoder.map(StyleProperty.JustifyContent(_))
      case StylePropertyName.Width => length.map(StyleProperty.Width(_))
      case StylePropertyName.Height => length.map(StyleProperty.Height(_))
      case StylePropertyName.MinWidth => length.map(StyleProperty.MinWidth(_))
      case StylePropertyName.MinHeight => length.map(StyleProperty.MinHeight(_))
      case StylePropertyName.MaxWidth => length.map(StyleProperty.MaxWidth(_))
      case StylePropertyName.MaxHeight => length.map(StyleProperty.MaxHeight(_))
      case StylePropertyName.PaddingTop => definiteLength.map(StyleProperty.PaddingTop(_))
      case StylePropertyName.PaddingRight => definiteLength.map(StyleProperty.PaddingRight(_))
      case StylePropertyName.PaddingBottom => definiteLength.map(StyleProperty.PaddingBottom(_))
      case StylePropertyName.PaddingLeft => definiteLength.map(StyleProperty.PaddingLeft(_))
      case StylePropertyName.MarginTop => length.map(StyleProperty.MarginTop(_))
      case StylePropertyName.MarginRight => length.map(StyleProperty.MarginRight(_))
      case StylePropertyName.MarginBottom => length.map(StyleProperty.MarginBottom(_))
      case StylePropertyName.MarginLeft => length.map(StyleProperty.MarginLeft(_))
      case StylePropertyName.ColumnGap => definiteLength.map(StyleProperty.ColumnGap(_))
      case StylePropertyName.RowGap => definiteLength.map(StyleProperty.RowGap(_))
      case StylePropertyName.BorderTopWidth => absoluteLength.map(StyleProperty.BorderTopWidth(_))
      case StylePropertyName.BorderRightWidth => absoluteLength.map(StyleProperty.BorderRightWidth(_))
      case StylePropertyName.BorderBottomWidth => absoluteLength.map(StyleProperty.BorderBottomWidth(_))
      case StylePropertyName.BorderLeftWidth => absoluteLength.map(StyleProperty.BorderLeftWidth(_))
      case StylePropertyName.TopLeftRadius => absoluteLength.map(StyleProperty.TopLeftRadius(_))
      case StylePropertyName.TopRightRadius => absoluteLength.map(StyleProperty.TopRightRadius(_))
      case StylePropertyName.BottomRightRadius => absoluteLength.map(StyleProperty.BottomRightRadius(_))
      case StylePropertyName.BottomLeftRadius => absoluteLength.map(StyleProperty.BottomLeftRadius(_))
      case StylePropertyName.Background => color.map(StyleProperty.Background(_))
      case StylePropertyName.BorderColor => color.map(StyleProperty.BorderColor(_))
      case StylePropertyName.TextColor => color.map(StyleProperty.TextColor(_))
      case StylePropertyName.TextSize => absoluteLength.map(StyleProperty.TextSize(_))
      case StylePropertyName.Opacity => opacity.map(StyleProperty.Opacity(_))
      case StylePropertyName.Cursor => CodeTable.cursorStyle.decoder.map(StyleProperty.Cursor(_))
      case StylePropertyName.OverflowX => CodeTable.overflow.decoder.map(StyleProperty.OverflowX(_))
      case StylePropertyName.OverflowY => CodeTable.overflow.decoder.map(StyleProperty.OverflowY(_))
    }

}
