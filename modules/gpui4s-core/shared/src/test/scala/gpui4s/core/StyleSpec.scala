package gpui4s.core

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object StyleSpec extends Properties {

  override def tests: List[Test] = List(
    property("Monoid[Style]: the empty style is the identity on both sides", testIdentity),
    property("Monoid[Style]: combine is associative", testAssociativity),
    property("Monoid[Style]: the right side wins for each property", testRightWins),
    property("Monoid[Style]: a style with all properties replaces each property of the left style", testFullStyle),
    example("the generators have one setter for each property of a style", testSetters),
    example("Int: px and rems give a finite length for each limit", testUnits),
    example("the methods accept each type of length", testLengths),
    example("the methods for sides and corners set the correct properties", testSides),
    example("the methods for flexbox set the values that GPUI sets", testFlexbox),
    example("the methods for colors set the correct properties", testColors),
    example("the methods for opacity, overflow and the cursor set the values that GPUI sets", testEffects),
    property("hover and active merge a style, and change nothing else", testStates),
    example("a style and a div have the same methods", testStyleAndDiv),
    example("a length of the wrong type does not compile", testWrongTypes),
  )

  private def pixels(value: Float): AbsoluteLength         = AbsoluteLength.InPixels(Pixels.unsafeFrom(value))
  private def definitePixels(value: Float): DefiniteLength = DefiniteLength.Absolute(pixels(value))
  private def lengthPixels(value: Float): Length           = Length.Definite(definitePixels(value))

  def testIdentity: Property =
    for {
      style <- CoreGens.genStyle.log("style")
    } yield Result.all(List((style |+| Style.empty) ==== style, (Style.empty |+| style) ==== style))

  def testAssociativity: Property =
    for {
      a <- CoreGens.genStyle.log("a")
      b <- CoreGens.genStyle.log("b")
      c <- CoreGens.genStyle.log("c")
    } yield ((a |+| b) |+| c) ==== (a |+| (b |+| c))

  /** Compares each field through the fields of the case class, so a field that `combine` mixes up is found. */
  def testRightWins: Property =
    for {
      a <- CoreGens.genStyle.log("a")
      b <- CoreGens.genStyle.log("b")
    } yield {
      val expected = a.productIterator.toList.zip(b.productIterator.toList).map {
        case (left, None) => left
        case (_, right) => right
      }
      (a |+| b).productIterator.toList ==== expected
    }

  def testFullStyle: Property =
    for {
      a <- CoreGens.genFullStyle.log("a")
      b <- CoreGens.genFullStyle.log("b")
    } yield (a |+| b) ==== b

  def testSetters: Result = {
    val changed = CoreGens.genSetters.map { setter =>
      setter
        .run(Size(10), core.Seed.fromLong(1L))
        .value match {
        case (_, Some(set)) =>
          set(Style.empty).productIterator.toList.zipWithIndex.collect { case (Some(_), index) => index }
        case (_, None) => List.empty
      }
    }
    changed ==== Style.empty.productIterator.toList.indices.toList.map(List(_))
  }

  def testUnits: Result =
    Result.all(
      List(
        8.px ==== Pixels(8f),
        -3.px ==== Pixels(-3f),
        2.rems ==== Rems(2f),
        Int.MaxValue.px.value ==== Int.MaxValue.toFloat,
        Int.MinValue.px.value ==== Int.MinValue.toFloat,
        Int.MinValue.rems.value ==== Int.MinValue.toFloat,
      )
    )

  def testLengths: Result =
    Result.all(
      List(
        Style.empty.w(8.px).width ==== Some(lengthPixels(8f)),
        Style.empty.w(2.rems).width ====
          Some(Length.Definite(DefiniteLength.Absolute(AbsoluteLength.InRems(Rems(2f))))),
        Style.empty.w(Fraction(0.5f)).width ==== Some(Length.Definite(DefiniteLength.Relative(Fraction(0.5f)))),
        Style.empty.w(Length.Auto).width ==== Some(Length.Auto),
        Style.empty.w(pixels(1f)).width ==== Some(lengthPixels(1f)),
        Style.empty.w(definitePixels(1f)).width ==== Some(lengthPixels(1f)),
        Style.empty.gap(Fraction(0.5f)).rowGap ==== Some(DefiniteLength.Relative(Fraction(0.5f))),
        Style.empty.textSize(1.rems).textSizeValue ==== Some(AbsoluteLength.InRems(Rems(1f))),
      )
    )

  def testSides: Result = {
    val p = definitePixels(1f).some
    val m = lengthPixels(1f).some
    val b = pixels(1f).some
    val e = Style.empty
    Result.all(
      List(
        e.p(1.px) ==== e.copy(paddingTop = p, paddingRight = p, paddingBottom = p, paddingLeft = p),
        e.px(1.px) ==== e.copy(paddingRight = p, paddingLeft = p),
        e.py(1.px) ==== e.copy(paddingTop = p, paddingBottom = p),
        e.pt(1.px) ==== e.copy(paddingTop = p),
        e.pr(1.px) ==== e.copy(paddingRight = p),
        e.pb(1.px) ==== e.copy(paddingBottom = p),
        e.pl(1.px) ==== e.copy(paddingLeft = p),
        e.m(1.px) ==== e.copy(marginTop = m, marginRight = m, marginBottom = m, marginLeft = m),
        e.mx(1.px) ==== e.copy(marginRight = m, marginLeft = m),
        e.my(1.px) ==== e.copy(marginTop = m, marginBottom = m),
        e.mt(1.px) ==== e.copy(marginTop = m),
        e.mr(1.px) ==== e.copy(marginRight = m),
        e.mb(1.px) ==== e.copy(marginBottom = m),
        e.ml(1.px) ==== e.copy(marginLeft = m),
        e.gap(1.px) ==== e.copy(columnGap = p, rowGap = p),
        e.gapX(1.px) ==== e.copy(columnGap = p),
        e.gapY(1.px) ==== e.copy(rowGap = p),
        e.border(1.px) ====
          e.copy(borderTopWidth = b, borderRightWidth = b, borderBottomWidth = b, borderLeftWidth = b),
        e.borderX(1.px) ==== e.copy(borderRightWidth = b, borderLeftWidth = b),
        e.borderY(1.px) ==== e.copy(borderTopWidth = b, borderBottomWidth = b),
        e.borderT(1.px) ==== e.copy(borderTopWidth = b),
        e.borderR(1.px) ==== e.copy(borderRightWidth = b),
        e.borderB(1.px) ==== e.copy(borderBottomWidth = b),
        e.borderL(1.px) ==== e.copy(borderLeftWidth = b),
        e.rounded(1.px) ====
          e.copy(topLeftRadius = b, topRightRadius = b, bottomRightRadius = b, bottomLeftRadius = b),
        e.roundedT(1.px) ==== e.copy(topLeftRadius = b, topRightRadius = b),
        e.roundedR(1.px) ==== e.copy(topRightRadius = b, bottomRightRadius = b),
        e.roundedB(1.px) ==== e.copy(bottomRightRadius = b, bottomLeftRadius = b),
        e.roundedL(1.px) ==== e.copy(topLeftRadius = b, bottomLeftRadius = b),
        e.roundedTl(1.px) ==== e.copy(topLeftRadius = b),
        e.roundedTr(1.px) ==== e.copy(topRightRadius = b),
        e.roundedBr(1.px) ==== e.copy(bottomRightRadius = b),
        e.roundedBl(1.px) ==== e.copy(bottomLeftRadius = b),
        e.w(1.px) ==== e.copy(width = m),
        e.h(1.px) ==== e.copy(height = m),
        e.size(1.px) ==== e.copy(width = m, height = m),
        e.minW(1.px) ==== e.copy(minWidth = m),
        e.minH(1.px) ==== e.copy(minHeight = m),
        e.minSize(1.px) ==== e.copy(minWidth = m, minHeight = m),
        e.maxW(1.px) ==== e.copy(maxWidth = m),
        e.maxH(1.px) ==== e.copy(maxHeight = m),
        e.maxSize(1.px) ==== e.copy(maxWidth = m, maxHeight = m),
      )
    )
  }

  /** The expected values are the ones of gpui 0.3.0, `src/styled.rs`. */
  def testFlexbox: Result = {
    val e = Style.empty
    Result.all(
      List(
        e.block.display ==== Some(Display.Block),
        e.flex.display ==== Some(Display.Flex),
        e.hidden.display ==== Some(Display.None),
        e.flexRow.flexDirection ==== Some(FlexDirection.Row),
        e.flexCol.flexDirection ==== Some(FlexDirection.Column),
        e.flexRowReverse.flexDirection ==== Some(FlexDirection.RowReverse),
        e.flexColReverse.flexDirection ==== Some(FlexDirection.ColumnReverse),
        e.flexWrap.flexWrapValue ==== Some(FlexWrap.Wrap),
        e.flexWrapReverse.flexWrapValue ==== Some(FlexWrap.WrapReverse),
        e.flexNowrap.flexWrapValue ==== Some(FlexWrap.NoWrap),
        e.flexGrow(FlexFactor(2f)) ==== e.copy(flexGrowValue = FlexFactor(2f).some),
        e.flexShrink(FlexFactor(2f)) ==== e.copy(flexShrinkValue = FlexFactor(2f).some),
        e.flexBasis(1.px) ==== e.copy(flexBasisValue = lengthPixels(1f).some),
        List(e.itemsStart, e.itemsEnd, e.itemsCenter, e.itemsBaseline, e.itemsStretch).map(_.alignItems) ====
          List(
            AlignItems.FlexStart,
            AlignItems.FlexEnd,
            AlignItems.Center,
            AlignItems.Baseline,
            AlignItems.Stretch,
          ).map(_.some),
        List(e.selfStart, e.selfEnd, e.selfFlexStart, e.selfFlexEnd, e.selfCenter, e.selfBaseline, e.selfStretch)
          .map(_.alignSelf) ==== AlignItems.values.toList.map(_.some),
        List(
          e.contentStart,
          e.contentEnd,
          e.contentCenter,
          e.contentStretch,
          e.contentBetween,
          e.contentEvenly,
          e.contentAround,
        ).map(_.alignContent) ==== AlignContent.values.toList.drop(2).map(_.some),
        List(
          e.justifyStart,
          e.justifyEnd,
          e.justifyCenter,
          e.justifyBetween,
          e.justifyEvenly,
          e.justifyAround,
        ).map(_.justifyContent) ====
          List(
            AlignContent.Start,
            AlignContent.End,
            AlignContent.Center,
            AlignContent.SpaceBetween,
            AlignContent.SpaceEvenly,
            AlignContent.SpaceAround,
          ).map(_.some),
      )
    )
  }

  def testColors: Result = {
    val color = Color(ColorChannel(0x2e), ColorChannel(0x7d), ColorChannel(0x32), ColorChannel(0x80))
    val e     = Style.empty
    Result.all(
      List(
        Color.rgba(0x2e7d3280) ==== color,
        Color.rgb(0x2e7d32) ==== color.copy(alpha = ColorChannel(255)),
        Color.rgb(-1) ==== Color.rgba(-1),
        e.bg(color) ==== e.copy(background = color.some),
        e.borderColor(color) ==== e.copy(borderColorValue = color.some),
        e.textColor(color) ==== e.copy(textColorValue = color.some),
      )
    )
  }

  def testEffects: Result = {
    val e      = Style.empty
    val hidden = Overflow.Hidden.some
    val scroll = Overflow.Scroll.some
    Result.all(
      List(
        e.opacity(Opacity(0.5f)) ==== e.copy(opacityValue = Opacity(0.5f).some),
        e.overflowHidden ==== e.copy(overflowX = hidden, overflowY = hidden),
        e.overflowXHidden ==== e.copy(overflowX = hidden),
        e.overflowYHidden ==== e.copy(overflowY = hidden),
        e.overflowScroll ==== e.copy(overflowX = scroll, overflowY = scroll),
        e.overflowXScroll ==== e.copy(overflowX = scroll),
        e.overflowYScroll ==== e.copy(overflowY = scroll),
        e.cursor(CursorStyle.DragLink) ==== e.copy(cursorValue = CursorStyle.DragLink.some),
      ) :::
        // The expected values are the ones of gpui-macros 0.3.0, `src/styles.rs`.
        List(
          e.cursorDefault      -> CursorStyle.Arrow,
          e.cursorPointer      -> CursorStyle.PointingHand,
          e.cursorText         -> CursorStyle.IBeam,
          e.cursorMove         -> CursorStyle.ClosedHand,
          e.cursorNotAllowed   -> CursorStyle.OperationNotAllowed,
          e.cursorContextMenu  -> CursorStyle.ContextualMenu,
          e.cursorCrosshair    -> CursorStyle.Crosshair,
          e.cursorVerticalText -> CursorStyle.IBeamCursorForVerticalLayout,
          e.cursorAlias        -> CursorStyle.DragLink,
          e.cursorCopy         -> CursorStyle.DragCopy,
          e.cursorNoDrop       -> CursorStyle.OperationNotAllowed,
          e.cursorGrab         -> CursorStyle.OpenHand,
          e.cursorGrabbing     -> CursorStyle.ClosedHand,
          e.cursorEwResize     -> CursorStyle.ResizeLeftRight,
          e.cursorNsResize     -> CursorStyle.ResizeUpDown,
          e.cursorNeswResize   -> CursorStyle.ResizeUpRightDownLeft,
          e.cursorNwseResize   -> CursorStyle.ResizeUpLeftDownRight,
          e.cursorColResize    -> CursorStyle.ResizeColumn,
          e.cursorRowResize    -> CursorStyle.ResizeRow,
          e.cursorNResize      -> CursorStyle.ResizeUp,
          e.cursorEResize      -> CursorStyle.ResizeRight,
          e.cursorSResize      -> CursorStyle.ResizeDown,
          e.cursorWResize      -> CursorStyle.ResizeLeft,
        ).map { case (style, expected) => style ==== e.copy(cursorValue = expected.some) }
    )
  }

  def testStates: Property =
    for {
      base   <- CoreGens.genStyle.log("base")
      first  <- CoreGens.genStyle.log("first")
      second <- CoreGens.genStyle.log("second")
    } yield {
      val element                                                 = div.withStyle(base)(text("a"))
      val hovered                                                 = element.hover(first).hover(second)
      val pressed                                                 = element.active(first).active(second)
      val both                                                    = first |+| second
      def styles(change: StateStyles => StateStyles): StateStyles = change(StateStyles.empty.copy(base = base))
      Result.all(
        List(
          hovered.styles ==== styles(_.copy(hover = both)),
          pressed.styles ==== styles(_.copy(active = both)),
          hovered.active(first).styles ==== styles(_.copy(hover = both, active = first)),
          element.inFocus(first).inFocus(second).styles ==== styles(_.copy(inFocus = both)),
          element.focus(first).focus(second).styles ==== styles(_.copy(focus = both)),
          element.focusVisible(first).focusVisible(second).styles ==== styles(_.copy(focusVisible = both)),
          element.dragOver(first).dragOver(second).styles ==== styles(_.copy(dragOver = both)),
          hovered.children ==== element.children,
          // A style method after `hover` changes the base style.
          hovered.flex.styles ==== StateStyles.empty.copy(base = base.flex, hover = both),
        )
      )
    }

  def testStyleAndDiv: Result = {
    val style = Style.empty.flex.gap(8.px)
    Result.all(
      List(
        div.flex.gap(8.px).styles ==== StateStyles.empty.copy(base = style),
        div.px(1.px).withStyle(style.px(2.px)).styles ==== StateStyles.empty.copy(base = style.px(2.px)),
      )
    )
  }

  def testWrongTypes: Result =
    Result.all(
      List(
        Result.assert(!scala.compiletime.testing.typeChecks("Style.empty.gap(Length.Auto)")).log("gap: auto"),
        Result.assert(!scala.compiletime.testing.typeChecks("Style.empty.border(Fraction(0.5f))")).log("border"),
        Result.assert(!scala.compiletime.testing.typeChecks("Style.empty.w(8)")).log("a number with no unit"),
        Result.assert(scala.compiletime.testing.typeChecks("Style.empty.gap(8.px)")).log("the correct code compiles"),
      )
    )

}
