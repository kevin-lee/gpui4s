package gpui4s.core

import cats.syntax.all.*

/** A value that has a style: a `div`, or a style itself.
  *
  * The methods have the names of GPUI's `Styled` in camel case, and set the same properties.
  *
  * A length has a `using` clause and not a context bound. With a context bound, Scala 3.3 takes the children in
  * `div.gap(8.px)(children)` as the type class.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
trait Styled[A] {
  def modifyStyle(a: A)(f: Style => Style): A
}
object Styled {

  given styledStyle: Styled[Style] with {
    override def modifyStyle(a: Style)(f: Style => Style): Style = f(a)
  }

  given styledDiv[Msg]: Styled[Element.Div[Msg]] with {
    override def modifyStyle(a: Element.Div[Msg])(f: Style => Style): Element.Div[Msg] =
      new Element.Div(f(a.style), a.clickHandler, a.children)
  }

}

/* `px` is the unit of a number here, and the horizontal padding of a styled value below, as in GPUI.
 * Scala needs both in one file. The type of the receiver selects one of them.
 */
extension (number: Int) {

  /** A length in pixels. Each `Int` gives a finite number, so it cannot fail.
    * For a number with a fraction, use `Pixels(1.5f)`, or `Pixels.from` for a calculated number.
    */
  @SuppressWarnings(Array("org.wartremover.warts.Overloading"))
  def px: Pixels = Pixels.unsafeFrom(number.toFloat)

  /** A length that is relative to the font size of the root element. */
  def rems: Rems = Rems.unsafeFrom(number.toFloat)
}

extension [A](a: A)(using styled: Styled[A]) {

  def block: A = styled.modifyStyle(a)(_.copy(display = Display.Block.some))

  def flex: A = styled.modifyStyle(a)(_.copy(display = Display.Flex.some))

  /** The element and its children do not show and take no space. */
  def hidden: A = styled.modifyStyle(a)(_.copy(display = Display.None.some))

  def flexRow: A = styled.modifyStyle(a)(_.copy(flexDirection = FlexDirection.Row.some))

  def flexCol: A = styled.modifyStyle(a)(_.copy(flexDirection = FlexDirection.Column.some))

  def flexRowReverse: A = styled.modifyStyle(a)(_.copy(flexDirection = FlexDirection.RowReverse.some))

  def flexColReverse: A = styled.modifyStyle(a)(_.copy(flexDirection = FlexDirection.ColumnReverse.some))

  def flexWrap: A = styled.modifyStyle(a)(_.copy(flexWrapValue = FlexWrap.Wrap.some))

  def flexWrapReverse: A = styled.modifyStyle(a)(_.copy(flexWrapValue = FlexWrap.WrapReverse.some))

  def flexNowrap: A = styled.modifyStyle(a)(_.copy(flexWrapValue = FlexWrap.NoWrap.some))

  def flexGrow(factor: FlexFactor): A   = styled.modifyStyle(a)(_.copy(flexGrowValue = factor.some))
  def flexShrink(factor: FlexFactor): A = styled.modifyStyle(a)(_.copy(flexShrinkValue = factor.some))

  def flexBasis[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(flexBasisValue = length.toLength.some))

  def itemsStart: A = styled.modifyStyle(a)(_.copy(alignItems = AlignItems.FlexStart.some))

  def itemsEnd: A = styled.modifyStyle(a)(_.copy(alignItems = AlignItems.FlexEnd.some))

  def itemsCenter: A = styled.modifyStyle(a)(_.copy(alignItems = AlignItems.Center.some))

  def itemsBaseline: A = styled.modifyStyle(a)(_.copy(alignItems = AlignItems.Baseline.some))

  def itemsStretch: A = styled.modifyStyle(a)(_.copy(alignItems = AlignItems.Stretch.some))

  def selfStart: A = styled.modifyStyle(a)(_.copy(alignSelf = AlignItems.Start.some))

  def selfEnd: A = styled.modifyStyle(a)(_.copy(alignSelf = AlignItems.End.some))

  def selfFlexStart: A = styled.modifyStyle(a)(_.copy(alignSelf = AlignItems.FlexStart.some))

  def selfFlexEnd: A = styled.modifyStyle(a)(_.copy(alignSelf = AlignItems.FlexEnd.some))

  def selfCenter: A = styled.modifyStyle(a)(_.copy(alignSelf = AlignItems.Center.some))

  def selfBaseline: A = styled.modifyStyle(a)(_.copy(alignSelf = AlignItems.Baseline.some))

  def selfStretch: A = styled.modifyStyle(a)(_.copy(alignSelf = AlignItems.Stretch.some))

  def contentStart: A = styled.modifyStyle(a)(_.copy(alignContent = AlignContent.FlexStart.some))

  def contentEnd: A = styled.modifyStyle(a)(_.copy(alignContent = AlignContent.FlexEnd.some))

  def contentCenter: A = styled.modifyStyle(a)(_.copy(alignContent = AlignContent.Center.some))

  def contentStretch: A = styled.modifyStyle(a)(_.copy(alignContent = AlignContent.Stretch.some))

  def contentBetween: A = styled.modifyStyle(a)(_.copy(alignContent = AlignContent.SpaceBetween.some))

  def contentAround: A = styled.modifyStyle(a)(_.copy(alignContent = AlignContent.SpaceAround.some))

  def contentEvenly: A = styled.modifyStyle(a)(_.copy(alignContent = AlignContent.SpaceEvenly.some))

  def justifyStart: A = styled.modifyStyle(a)(_.copy(justifyContent = AlignContent.Start.some))

  def justifyEnd: A = styled.modifyStyle(a)(_.copy(justifyContent = AlignContent.End.some))

  def justifyCenter: A = styled.modifyStyle(a)(_.copy(justifyContent = AlignContent.Center.some))

  def justifyBetween: A = styled.modifyStyle(a)(_.copy(justifyContent = AlignContent.SpaceBetween.some))

  def justifyAround: A = styled.modifyStyle(a)(_.copy(justifyContent = AlignContent.SpaceAround.some))

  def justifyEvenly: A = styled.modifyStyle(a)(_.copy(justifyContent = AlignContent.SpaceEvenly.some))

  def w[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(width = length.toLength.some))

  def h[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(height = length.toLength.some))

  def size[L](length: L)(using ToLength[L]): A = {
    val value = length.toLength.some
    styled.modifyStyle(a)(_.copy(width = value, height = value))
  }

  def minW[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(minWidth = length.toLength.some))

  def minH[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(minHeight = length.toLength.some))

  def minSize[L](length: L)(using ToLength[L]): A = {
    val value = length.toLength.some
    styled.modifyStyle(a)(_.copy(minWidth = value, minHeight = value))
  }

  def maxW[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(maxWidth = length.toLength.some))

  def maxH[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(maxHeight = length.toLength.some))

  def maxSize[L](length: L)(using ToLength[L]): A = {
    val value = length.toLength.some
    styled.modifyStyle(a)(_.copy(maxWidth = value, maxHeight = value))
  }

  /** The padding on all 4 sides. */
  def p[L](length: L)(using ToDefiniteLength[L]): A = {
    val value = length.toDefiniteLength.some
    styled.modifyStyle(a)(_.copy(paddingTop = value, paddingRight = value, paddingBottom = value, paddingLeft = value))
  }

  /** The padding on the left and on the right. */
  @SuppressWarnings(Array("org.wartremover.warts.Overloading"))
  def px[L](length: L)(using ToDefiniteLength[L]): A = {
    val value = length.toDefiniteLength.some
    styled.modifyStyle(a)(_.copy(paddingRight = value, paddingLeft = value))
  }

  /** The padding at the top and at the bottom. */
  def py[L](length: L)(using ToDefiniteLength[L]): A = {
    val value = length.toDefiniteLength.some
    styled.modifyStyle(a)(_.copy(paddingTop = value, paddingBottom = value))
  }

  def pt[L](length: L)(using ToDefiniteLength[L]): A =
    styled.modifyStyle(a)(_.copy(paddingTop = length.toDefiniteLength.some))

  def pr[L](length: L)(using ToDefiniteLength[L]): A =
    styled.modifyStyle(a)(_.copy(paddingRight = length.toDefiniteLength.some))

  def pb[L](length: L)(using ToDefiniteLength[L]): A =
    styled.modifyStyle(a)(_.copy(paddingBottom = length.toDefiniteLength.some))

  def pl[L](length: L)(using ToDefiniteLength[L]): A =
    styled.modifyStyle(a)(_.copy(paddingLeft = length.toDefiniteLength.some))

  /** The margin on all 4 sides. */
  def m[L](length: L)(using ToLength[L]): A = {
    val value = length.toLength.some
    styled.modifyStyle(a)(_.copy(marginTop = value, marginRight = value, marginBottom = value, marginLeft = value))
  }

  /** The margin on the left and on the right. */
  def mx[L](length: L)(using ToLength[L]): A = {
    val value = length.toLength.some
    styled.modifyStyle(a)(_.copy(marginRight = value, marginLeft = value))
  }

  /** The margin at the top and at the bottom. */
  def my[L](length: L)(using ToLength[L]): A = {
    val value = length.toLength.some
    styled.modifyStyle(a)(_.copy(marginTop = value, marginBottom = value))
  }

  def mt[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(marginTop = length.toLength.some))

  def mr[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(marginRight = length.toLength.some))

  def mb[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(marginBottom = length.toLength.some))

  def ml[L](length: L)(using ToLength[L]): A =
    styled.modifyStyle(a)(_.copy(marginLeft = length.toLength.some))

  def gap[L](length: L)(using ToDefiniteLength[L]): A = {
    val value = length.toDefiniteLength.some
    styled.modifyStyle(a)(_.copy(columnGap = value, rowGap = value))
  }

  def gapX[L](length: L)(using ToDefiniteLength[L]): A =
    styled.modifyStyle(a)(_.copy(columnGap = length.toDefiniteLength.some))

  def gapY[L](length: L)(using ToDefiniteLength[L]): A =
    styled.modifyStyle(a)(_.copy(rowGap = length.toDefiniteLength.some))

  /** The width of the border on all 4 sides. */
  def border[L](length: L)(using ToAbsoluteLength[L]): A = {
    val value = length.toAbsoluteLength.some
    styled.modifyStyle(a)(
      _.copy(borderTopWidth = value, borderRightWidth = value, borderBottomWidth = value, borderLeftWidth = value)
    )
  }

  def borderX[L](length: L)(using ToAbsoluteLength[L]): A = {
    val value = length.toAbsoluteLength.some
    styled.modifyStyle(a)(_.copy(borderRightWidth = value, borderLeftWidth = value))
  }

  def borderY[L](length: L)(using ToAbsoluteLength[L]): A = {
    val value = length.toAbsoluteLength.some
    styled.modifyStyle(a)(_.copy(borderTopWidth = value, borderBottomWidth = value))
  }

  def borderT[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(borderTopWidth = length.toAbsoluteLength.some))

  def borderR[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(borderRightWidth = length.toAbsoluteLength.some))

  def borderB[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(borderBottomWidth = length.toAbsoluteLength.some))

  def borderL[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(borderLeftWidth = length.toAbsoluteLength.some))

  /** The radius of all 4 corners. */
  def rounded[L](length: L)(using ToAbsoluteLength[L]): A = {
    val value = length.toAbsoluteLength.some
    styled.modifyStyle(a)(
      _.copy(topLeftRadius = value, topRightRadius = value, bottomRightRadius = value, bottomLeftRadius = value)
    )
  }

  def roundedT[L](length: L)(using ToAbsoluteLength[L]): A = {
    val value = length.toAbsoluteLength.some
    styled.modifyStyle(a)(_.copy(topLeftRadius = value, topRightRadius = value))
  }

  def roundedR[L](length: L)(using ToAbsoluteLength[L]): A = {
    val value = length.toAbsoluteLength.some
    styled.modifyStyle(a)(_.copy(topRightRadius = value, bottomRightRadius = value))
  }

  def roundedB[L](length: L)(using ToAbsoluteLength[L]): A = {
    val value = length.toAbsoluteLength.some
    styled.modifyStyle(a)(_.copy(bottomRightRadius = value, bottomLeftRadius = value))
  }

  def roundedL[L](length: L)(using ToAbsoluteLength[L]): A = {
    val value = length.toAbsoluteLength.some
    styled.modifyStyle(a)(_.copy(topLeftRadius = value, bottomLeftRadius = value))
  }

  def roundedTl[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(topLeftRadius = length.toAbsoluteLength.some))

  def roundedTr[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(topRightRadius = length.toAbsoluteLength.some))

  def roundedBr[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(bottomRightRadius = length.toAbsoluteLength.some))

  def roundedBl[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(bottomLeftRadius = length.toAbsoluteLength.some))

  def bg(color: Color): A          = styled.modifyStyle(a)(_.copy(background = color.some))
  def borderColor(color: Color): A = styled.modifyStyle(a)(_.copy(borderColorValue = color.some))
  def textColor(color: Color): A   = styled.modifyStyle(a)(_.copy(textColorValue = color.some))

  def textSize[L](length: L)(using ToAbsoluteLength[L]): A =
    styled.modifyStyle(a)(_.copy(textSizeValue = length.toAbsoluteLength.some))

  /** Merges `style` into the style of this value. For each property, `style` wins. */
  def withStyle(style: Style): A = styled.modifyStyle(a)(_ |+| style)

}
