package gpui4s.protocol

import gpui4s.core.*
import hedgehog.*

/** Generators for each message of the protocol.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ProtocolGens {

  def genFinite: Gen[Float] =
    Gen.frequency1(
      8 -> Gen
        .int(Range.linearFrom(0, Int.MinValue, Int.MaxValue))
        .map(java.lang.Float.intBitsToFloat)
        .map(value => if (value.isNaN || value.isInfinite) 1f else value),
      1 -> Gen.element1(0f, -0f, Float.MaxValue, Float.MinValue, Float.MinPositiveValue),
    )

  def genId: Gen[Long]              = Gen.long(Range.linearFrom(0L, Long.MinValue, Long.MaxValue))
  def genNodeId: Gen[NodeId]        = genId.map(NodeId(_))
  def genWindowId: Gen[WindowId]    = genId.map(WindowId(_))
  def genIndex: Gen[ChildIndex]     = Gen.int(Range.linear(0, Int.MaxValue)).map(ChildIndex.unsafeFrom)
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

  private def genOf[A](values: Array[A]): Gen[A] =
    Gen.elementUnsafe(values.toList)

  /** The match has no wildcard, so a new property without a generator does not compile. */
  def genStyleProperty: Gen[StyleProperty] =
    genOf(StylePropertyName.values).flatMap {
      case StylePropertyName.Display => genOf(Display.values).map(StyleProperty.Display(_))
      case StylePropertyName.FlexDirection => genOf(FlexDirection.values).map(StyleProperty.FlexDirection(_))
      case StylePropertyName.FlexWrap => genOf(FlexWrap.values).map(StyleProperty.FlexWrap(_))
      case StylePropertyName.FlexGrow => genFactor.map(StyleProperty.FlexGrow(_))
      case StylePropertyName.FlexShrink => genFactor.map(StyleProperty.FlexShrink(_))
      case StylePropertyName.FlexBasis => genLength.map(StyleProperty.FlexBasis(_))
      case StylePropertyName.AlignItems => genOf(AlignItems.values).map(StyleProperty.AlignItems(_))
      case StylePropertyName.AlignSelf => genOf(AlignItems.values).map(StyleProperty.AlignSelf(_))
      case StylePropertyName.AlignContent => genOf(AlignContent.values).map(StyleProperty.AlignContent(_))
      case StylePropertyName.JustifyContent => genOf(AlignContent.values).map(StyleProperty.JustifyContent(_))
      case StylePropertyName.Width => genLength.map(StyleProperty.Width(_))
      case StylePropertyName.Height => genLength.map(StyleProperty.Height(_))
      case StylePropertyName.MinWidth => genLength.map(StyleProperty.MinWidth(_))
      case StylePropertyName.MinHeight => genLength.map(StyleProperty.MinHeight(_))
      case StylePropertyName.MaxWidth => genLength.map(StyleProperty.MaxWidth(_))
      case StylePropertyName.MaxHeight => genLength.map(StyleProperty.MaxHeight(_))
      case StylePropertyName.PaddingTop => genDefiniteLength.map(StyleProperty.PaddingTop(_))
      case StylePropertyName.PaddingRight => genDefiniteLength.map(StyleProperty.PaddingRight(_))
      case StylePropertyName.PaddingBottom => genDefiniteLength.map(StyleProperty.PaddingBottom(_))
      case StylePropertyName.PaddingLeft => genDefiniteLength.map(StyleProperty.PaddingLeft(_))
      case StylePropertyName.MarginTop => genLength.map(StyleProperty.MarginTop(_))
      case StylePropertyName.MarginRight => genLength.map(StyleProperty.MarginRight(_))
      case StylePropertyName.MarginBottom => genLength.map(StyleProperty.MarginBottom(_))
      case StylePropertyName.MarginLeft => genLength.map(StyleProperty.MarginLeft(_))
      case StylePropertyName.ColumnGap => genDefiniteLength.map(StyleProperty.ColumnGap(_))
      case StylePropertyName.RowGap => genDefiniteLength.map(StyleProperty.RowGap(_))
      case StylePropertyName.BorderTopWidth => genAbsoluteLength.map(StyleProperty.BorderTopWidth(_))
      case StylePropertyName.BorderRightWidth => genAbsoluteLength.map(StyleProperty.BorderRightWidth(_))
      case StylePropertyName.BorderBottomWidth => genAbsoluteLength.map(StyleProperty.BorderBottomWidth(_))
      case StylePropertyName.BorderLeftWidth => genAbsoluteLength.map(StyleProperty.BorderLeftWidth(_))
      case StylePropertyName.TopLeftRadius => genAbsoluteLength.map(StyleProperty.TopLeftRadius(_))
      case StylePropertyName.TopRightRadius => genAbsoluteLength.map(StyleProperty.TopRightRadius(_))
      case StylePropertyName.BottomRightRadius => genAbsoluteLength.map(StyleProperty.BottomRightRadius(_))
      case StylePropertyName.BottomLeftRadius => genAbsoluteLength.map(StyleProperty.BottomLeftRadius(_))
      case StylePropertyName.Background => genColor.map(StyleProperty.Background(_))
      case StylePropertyName.BorderColor => genColor.map(StyleProperty.BorderColor(_))
      case StylePropertyName.TextColor => genColor.map(StyleProperty.TextColor(_))
      case StylePropertyName.TextSize => genAbsoluteLength.map(StyleProperty.TextSize(_))
    }

  def genCommand: Gen[Command] =
    Gen.choice1(
      for {
        id   <- genNodeId
        kind <- genOf(NodeKind.values)
      } yield Command.CreateNode(id, kind),
      genNodeId.map(Command.RemoveNode(_)),
      for {
        parent <- genNodeId
        index  <- genIndex
        child  <- genNodeId
      } yield Command.InsertChild(parent, index, child),
      for {
        parent <- genNodeId
        from   <- genIndex
        to     <- genIndex
      } yield Command.MoveChild(parent, from, to),
      for {
        parent <- genNodeId
        child  <- genNodeId
      } yield Command.RemoveChild(parent, child),
      for {
        id   <- genNodeId
        text <- genText
      } yield Command.SetText(id, text),
      for {
        id         <- genNodeId
        state      <- genOf(StyleState.values)
        properties <- Gen.list(genStyleProperty, Range.linear(0, 20))
      } yield Command.SetStyle(id, state, properties),
      for {
        id         <- genNodeId
        state      <- genOf(StyleState.values)
        properties <- Gen.list(genOf(StylePropertyName.values), Range.linear(0, 20))
      } yield Command.ClearStyle(id, state, properties),
      for {
        id     <- genNodeId
        events <- Gen.element1(Set.empty[EventKind], Set(EventKind.Click))
      } yield Command.SetListeners(id, events),
      for {
        id     <- genWindowId
        title  <- genText
        width  <- genPixels
        height <- genPixels
        root   <- genNodeId
      } yield Command.OpenWindow(id, WindowOptions(title, width, height), root),
      genWindowId.map(Command.CloseWindow(_)),
      for {
        id    <- genWindowId
        title <- genText
      } yield Command.SetWindowTitle(id, title),
      Gen.constant(Command.Quit),
    )

  def genCommands: Gen[List[Command]] = Gen.list(genCommand, Range.linear(0, 20))

  def genEvent: Gen[Event] =
    Gen.choice1(
      for {
        node      <- genNodeId
        source    <- genOf(ClickSource.values)
        x         <- genPixels
        y         <- genPixels
        modifiers <- Gen.list(genOf(ModifierKey.values), Range.linear(0, 5))
        count     <- Gen.int(Range.linear(0, Int.MaxValue)).map(ClickCount.unsafeFrom)
      } yield Event.Click(node, source, Position(x, y), modifiers.toSet, count),
      genWindowId.map(Event.WindowOpened(_)),
      genWindowId.map(Event.WindowClosed(_)),
      for {
        id      <- genWindowId
        message <- genText
      } yield Event.StartFailed(StartFailure.WindowNotOpened(id, message)),
      genText.map(message => Event.StartFailed(StartFailure.FontNotLoaded(message))),
    )

  def genEvents: Gen[List[Event]] = Gen.list(genEvent, Range.linear(0, 20))

  def genBytes(range: Range[Int]): Gen[Array[Byte]] =
    Gen.list(Gen.byte(Range.constantFrom(0.toByte, Byte.MinValue, Byte.MaxValue)), range).map(_.toArray)

}
