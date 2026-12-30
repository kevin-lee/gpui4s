package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}
import gpui4s.core

/** The state of a node that a style applies to. When more than one is true, the later one of this order wins, as in
  * GPUI: `Base`, `InFocus`, `Focus`, `FocusVisible`, `Hover`, `Active`.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum StyleState derives Eq, Show {
  case Base

  /** While the mouse is over the node. */
  case Hover

  /** While a mouse button is down that went down over the node. */
  case Active

  /** While the node has the focus, or is inside a node that has it. */
  case InFocus

  /** While the node has the focus. */
  case Focus

  /** While the node has the focus and the last input came from the keyboard. */
  case FocusVisible

  /** While a person drags something over the node that it accepts. */
  case DragOver
}

/** One property of a style with its value. */
enum StyleProperty {
  case Display(value: core.Display)
  case FlexDirection(value: core.FlexDirection)
  case FlexWrap(value: core.FlexWrap)
  case FlexGrow(value: core.FlexFactor)
  case FlexShrink(value: core.FlexFactor)
  case FlexBasis(value: core.Length)
  case AlignItems(value: core.AlignItems)
  case AlignSelf(value: core.AlignItems)
  case AlignContent(value: core.AlignContent)
  case JustifyContent(value: core.AlignContent)
  case Width(value: core.Length)
  case Height(value: core.Length)
  case MinWidth(value: core.Length)
  case MinHeight(value: core.Length)
  case MaxWidth(value: core.Length)
  case MaxHeight(value: core.Length)
  case PaddingTop(value: core.DefiniteLength)
  case PaddingRight(value: core.DefiniteLength)
  case PaddingBottom(value: core.DefiniteLength)
  case PaddingLeft(value: core.DefiniteLength)
  case MarginTop(value: core.Length)
  case MarginRight(value: core.Length)
  case MarginBottom(value: core.Length)
  case MarginLeft(value: core.Length)
  case ColumnGap(value: core.DefiniteLength)
  case RowGap(value: core.DefiniteLength)
  case BorderTopWidth(value: core.AbsoluteLength)
  case BorderRightWidth(value: core.AbsoluteLength)
  case BorderBottomWidth(value: core.AbsoluteLength)
  case BorderLeftWidth(value: core.AbsoluteLength)
  case TopLeftRadius(value: core.AbsoluteLength)
  case TopRightRadius(value: core.AbsoluteLength)
  case BottomRightRadius(value: core.AbsoluteLength)
  case BottomLeftRadius(value: core.AbsoluteLength)
  case Background(value: core.Color)
  case BorderColor(value: core.Color)
  case TextColor(value: core.Color)
  case TextSize(value: core.AbsoluteLength)
  case Opacity(value: core.Opacity)
  case Cursor(value: core.CursorStyle)
  case OverflowX(value: core.Overflow)
  case OverflowY(value: core.Overflow)
}
object StyleProperty {
  /* kittens cannot derive these instances, because the enum has more than 32 cases.
   * The equality of Scala is correct here, because no value can be Not a Number (NaN).
   */
  given stylePropertyEq: Eq[StyleProperty]     = Eq.fromUniversalEquals
  given stylePropertyShow: Show[StyleProperty] = Show.fromToString

  extension (property: StyleProperty) {
    def name: StylePropertyName = property match {
      case StyleProperty.Display(_) => StylePropertyName.Display
      case StyleProperty.FlexDirection(_) => StylePropertyName.FlexDirection
      case StyleProperty.FlexWrap(_) => StylePropertyName.FlexWrap
      case StyleProperty.FlexGrow(_) => StylePropertyName.FlexGrow
      case StyleProperty.FlexShrink(_) => StylePropertyName.FlexShrink
      case StyleProperty.FlexBasis(_) => StylePropertyName.FlexBasis
      case StyleProperty.AlignItems(_) => StylePropertyName.AlignItems
      case StyleProperty.AlignSelf(_) => StylePropertyName.AlignSelf
      case StyleProperty.AlignContent(_) => StylePropertyName.AlignContent
      case StyleProperty.JustifyContent(_) => StylePropertyName.JustifyContent
      case StyleProperty.Width(_) => StylePropertyName.Width
      case StyleProperty.Height(_) => StylePropertyName.Height
      case StyleProperty.MinWidth(_) => StylePropertyName.MinWidth
      case StyleProperty.MinHeight(_) => StylePropertyName.MinHeight
      case StyleProperty.MaxWidth(_) => StylePropertyName.MaxWidth
      case StyleProperty.MaxHeight(_) => StylePropertyName.MaxHeight
      case StyleProperty.PaddingTop(_) => StylePropertyName.PaddingTop
      case StyleProperty.PaddingRight(_) => StylePropertyName.PaddingRight
      case StyleProperty.PaddingBottom(_) => StylePropertyName.PaddingBottom
      case StyleProperty.PaddingLeft(_) => StylePropertyName.PaddingLeft
      case StyleProperty.MarginTop(_) => StylePropertyName.MarginTop
      case StyleProperty.MarginRight(_) => StylePropertyName.MarginRight
      case StyleProperty.MarginBottom(_) => StylePropertyName.MarginBottom
      case StyleProperty.MarginLeft(_) => StylePropertyName.MarginLeft
      case StyleProperty.ColumnGap(_) => StylePropertyName.ColumnGap
      case StyleProperty.RowGap(_) => StylePropertyName.RowGap
      case StyleProperty.BorderTopWidth(_) => StylePropertyName.BorderTopWidth
      case StyleProperty.BorderRightWidth(_) => StylePropertyName.BorderRightWidth
      case StyleProperty.BorderBottomWidth(_) => StylePropertyName.BorderBottomWidth
      case StyleProperty.BorderLeftWidth(_) => StylePropertyName.BorderLeftWidth
      case StyleProperty.TopLeftRadius(_) => StylePropertyName.TopLeftRadius
      case StyleProperty.TopRightRadius(_) => StylePropertyName.TopRightRadius
      case StyleProperty.BottomRightRadius(_) => StylePropertyName.BottomRightRadius
      case StyleProperty.BottomLeftRadius(_) => StylePropertyName.BottomLeftRadius
      case StyleProperty.Background(_) => StylePropertyName.Background
      case StyleProperty.BorderColor(_) => StylePropertyName.BorderColor
      case StyleProperty.TextColor(_) => StylePropertyName.TextColor
      case StyleProperty.TextSize(_) => StylePropertyName.TextSize
      case StyleProperty.Opacity(_) => StylePropertyName.Opacity
      case StyleProperty.Cursor(_) => StylePropertyName.Cursor
      case StyleProperty.OverflowX(_) => StylePropertyName.OverflowX
      case StyleProperty.OverflowY(_) => StylePropertyName.OverflowY
    }
  }
}

/** The name of a property of a style. `code` is its number in the protocol. */
enum StylePropertyName(val code: Int) {
  case Display extends StylePropertyName(1)
  case FlexDirection extends StylePropertyName(2)
  case FlexWrap extends StylePropertyName(3)
  case FlexGrow extends StylePropertyName(4)
  case FlexShrink extends StylePropertyName(5)
  case FlexBasis extends StylePropertyName(6)
  case AlignItems extends StylePropertyName(7)
  case AlignSelf extends StylePropertyName(8)
  case AlignContent extends StylePropertyName(9)
  case JustifyContent extends StylePropertyName(10)
  case Width extends StylePropertyName(11)
  case Height extends StylePropertyName(12)
  case MinWidth extends StylePropertyName(13)
  case MinHeight extends StylePropertyName(14)
  case MaxWidth extends StylePropertyName(15)
  case MaxHeight extends StylePropertyName(16)
  case PaddingTop extends StylePropertyName(17)
  case PaddingRight extends StylePropertyName(18)
  case PaddingBottom extends StylePropertyName(19)
  case PaddingLeft extends StylePropertyName(20)
  case MarginTop extends StylePropertyName(21)
  case MarginRight extends StylePropertyName(22)
  case MarginBottom extends StylePropertyName(23)
  case MarginLeft extends StylePropertyName(24)
  case ColumnGap extends StylePropertyName(25)
  case RowGap extends StylePropertyName(26)
  case BorderTopWidth extends StylePropertyName(27)
  case BorderRightWidth extends StylePropertyName(28)
  case BorderBottomWidth extends StylePropertyName(29)
  case BorderLeftWidth extends StylePropertyName(30)
  case TopLeftRadius extends StylePropertyName(31)
  case TopRightRadius extends StylePropertyName(32)
  case BottomRightRadius extends StylePropertyName(33)
  case BottomLeftRadius extends StylePropertyName(34)
  case Background extends StylePropertyName(35)
  case BorderColor extends StylePropertyName(36)
  case TextColor extends StylePropertyName(37)
  case TextSize extends StylePropertyName(38)
  case Opacity extends StylePropertyName(39)
  case Cursor extends StylePropertyName(40)
  case OverflowX extends StylePropertyName(41)
  case OverflowY extends StylePropertyName(42)
}
object StylePropertyName {
  given stylePropertyNameEq: Eq[StylePropertyName]     = Eq.fromUniversalEquals
  given stylePropertyNameShow: Show[StylePropertyName] = Show.fromToString
}
