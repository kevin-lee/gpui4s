package gpui4s.core

import cats.syntax.all.*
import cats.{Eq, Monoid, Show}

/** How a `div` looks. A property that is `None` keeps the default of GPUI.
  *
  * Build it with the methods of [[HasStyle]], for example `Style.empty.flex.gap(8.px)`.
  *
  * A field has the suffix `Value` when a method of [[HasStyle]] has the same name, because a field hides that method.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class Style(
  display: Option[Display],
  flexDirection: Option[FlexDirection],
  flexWrapValue: Option[FlexWrap],
  flexGrowValue: Option[FlexFactor],
  flexShrinkValue: Option[FlexFactor],
  flexBasisValue: Option[Length],
  alignItems: Option[AlignItems],
  alignSelf: Option[AlignItems],
  alignContent: Option[AlignContent],
  justifyContent: Option[AlignContent],
  width: Option[Length],
  height: Option[Length],
  minWidth: Option[Length],
  minHeight: Option[Length],
  maxWidth: Option[Length],
  maxHeight: Option[Length],
  paddingTop: Option[DefiniteLength],
  paddingRight: Option[DefiniteLength],
  paddingBottom: Option[DefiniteLength],
  paddingLeft: Option[DefiniteLength],
  marginTop: Option[Length],
  marginRight: Option[Length],
  marginBottom: Option[Length],
  marginLeft: Option[Length],
  columnGap: Option[DefiniteLength],
  rowGap: Option[DefiniteLength],
  borderTopWidth: Option[AbsoluteLength],
  borderRightWidth: Option[AbsoluteLength],
  borderBottomWidth: Option[AbsoluteLength],
  borderLeftWidth: Option[AbsoluteLength],
  topLeftRadius: Option[AbsoluteLength],
  topRightRadius: Option[AbsoluteLength],
  bottomRightRadius: Option[AbsoluteLength],
  bottomLeftRadius: Option[AbsoluteLength],
  background: Option[Color],
  borderColorValue: Option[Color],
  textColorValue: Option[Color],
  textSizeValue: Option[AbsoluteLength],
) extends HasStyle
object Style {

  val empty: Style = Style(
    display = none,
    flexDirection = none,
    flexWrapValue = none,
    flexGrowValue = none,
    flexShrinkValue = none,
    flexBasisValue = none,
    alignItems = none,
    alignSelf = none,
    alignContent = none,
    justifyContent = none,
    width = none,
    height = none,
    minWidth = none,
    minHeight = none,
    maxWidth = none,
    maxHeight = none,
    paddingTop = none,
    paddingRight = none,
    paddingBottom = none,
    paddingLeft = none,
    marginTop = none,
    marginRight = none,
    marginBottom = none,
    marginLeft = none,
    columnGap = none,
    rowGap = none,
    borderTopWidth = none,
    borderRightWidth = none,
    borderBottomWidth = none,
    borderLeftWidth = none,
    topLeftRadius = none,
    topRightRadius = none,
    bottomRightRadius = none,
    bottomLeftRadius = none,
    background = none,
    borderColorValue = none,
    textColorValue = none,
    textSizeValue = none,
  )

  /* kittens cannot derive these instances, because the class has more than 32 fields.
   * The equality of Scala is correct here, because no value can be Not a Number (NaN).
   */
  given styleEq: Eq[Style]     = Eq.fromUniversalEquals
  given styleShow: Show[Style] = Show.fromToString

  /** For each property, the right style wins when it has a value. */
  given styleMonoid: Monoid[Style] with {
    override def empty: Style = Style.empty

    override def combine(x: Style, y: Style): Style = Style(
      display = y.display.orElse(x.display),
      flexDirection = y.flexDirection.orElse(x.flexDirection),
      flexWrapValue = y.flexWrapValue.orElse(x.flexWrapValue),
      flexGrowValue = y.flexGrowValue.orElse(x.flexGrowValue),
      flexShrinkValue = y.flexShrinkValue.orElse(x.flexShrinkValue),
      flexBasisValue = y.flexBasisValue.orElse(x.flexBasisValue),
      alignItems = y.alignItems.orElse(x.alignItems),
      alignSelf = y.alignSelf.orElse(x.alignSelf),
      alignContent = y.alignContent.orElse(x.alignContent),
      justifyContent = y.justifyContent.orElse(x.justifyContent),
      width = y.width.orElse(x.width),
      height = y.height.orElse(x.height),
      minWidth = y.minWidth.orElse(x.minWidth),
      minHeight = y.minHeight.orElse(x.minHeight),
      maxWidth = y.maxWidth.orElse(x.maxWidth),
      maxHeight = y.maxHeight.orElse(x.maxHeight),
      paddingTop = y.paddingTop.orElse(x.paddingTop),
      paddingRight = y.paddingRight.orElse(x.paddingRight),
      paddingBottom = y.paddingBottom.orElse(x.paddingBottom),
      paddingLeft = y.paddingLeft.orElse(x.paddingLeft),
      marginTop = y.marginTop.orElse(x.marginTop),
      marginRight = y.marginRight.orElse(x.marginRight),
      marginBottom = y.marginBottom.orElse(x.marginBottom),
      marginLeft = y.marginLeft.orElse(x.marginLeft),
      columnGap = y.columnGap.orElse(x.columnGap),
      rowGap = y.rowGap.orElse(x.rowGap),
      borderTopWidth = y.borderTopWidth.orElse(x.borderTopWidth),
      borderRightWidth = y.borderRightWidth.orElse(x.borderRightWidth),
      borderBottomWidth = y.borderBottomWidth.orElse(x.borderBottomWidth),
      borderLeftWidth = y.borderLeftWidth.orElse(x.borderLeftWidth),
      topLeftRadius = y.topLeftRadius.orElse(x.topLeftRadius),
      topRightRadius = y.topRightRadius.orElse(x.topRightRadius),
      bottomRightRadius = y.bottomRightRadius.orElse(x.bottomRightRadius),
      bottomLeftRadius = y.bottomLeftRadius.orElse(x.bottomLeftRadius),
      background = y.background.orElse(x.background),
      borderColorValue = y.borderColorValue.orElse(x.borderColorValue),
      textColorValue = y.textColorValue.orElse(x.textColorValue),
      textSizeValue = y.textSizeValue.orElse(x.textSizeValue),
    )
  }

}
