package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.Style
import gpui4s.protocol.*

/** The style of the app as properties of the protocol.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[gpui4s] object StyleProperties {

  /** The properties that have a value, in the order of the protocol. */
  def of(style: Style): List[StyleProperty] =
    List(
      style.display.map(StyleProperty.Display(_)),
      style.flexDirection.map(StyleProperty.FlexDirection(_)),
      style.flexWrapValue.map(StyleProperty.FlexWrap(_)),
      style.flexGrowValue.map(StyleProperty.FlexGrow(_)),
      style.flexShrinkValue.map(StyleProperty.FlexShrink(_)),
      style.flexBasisValue.map(StyleProperty.FlexBasis(_)),
      style.alignItems.map(StyleProperty.AlignItems(_)),
      style.alignSelf.map(StyleProperty.AlignSelf(_)),
      style.alignContent.map(StyleProperty.AlignContent(_)),
      style.justifyContent.map(StyleProperty.JustifyContent(_)),
      style.width.map(StyleProperty.Width(_)),
      style.height.map(StyleProperty.Height(_)),
      style.minWidth.map(StyleProperty.MinWidth(_)),
      style.minHeight.map(StyleProperty.MinHeight(_)),
      style.maxWidth.map(StyleProperty.MaxWidth(_)),
      style.maxHeight.map(StyleProperty.MaxHeight(_)),
      style.paddingTop.map(StyleProperty.PaddingTop(_)),
      style.paddingRight.map(StyleProperty.PaddingRight(_)),
      style.paddingBottom.map(StyleProperty.PaddingBottom(_)),
      style.paddingLeft.map(StyleProperty.PaddingLeft(_)),
      style.marginTop.map(StyleProperty.MarginTop(_)),
      style.marginRight.map(StyleProperty.MarginRight(_)),
      style.marginBottom.map(StyleProperty.MarginBottom(_)),
      style.marginLeft.map(StyleProperty.MarginLeft(_)),
      style.columnGap.map(StyleProperty.ColumnGap(_)),
      style.rowGap.map(StyleProperty.RowGap(_)),
      style.borderTopWidth.map(StyleProperty.BorderTopWidth(_)),
      style.borderRightWidth.map(StyleProperty.BorderRightWidth(_)),
      style.borderBottomWidth.map(StyleProperty.BorderBottomWidth(_)),
      style.borderLeftWidth.map(StyleProperty.BorderLeftWidth(_)),
      style.topLeftRadius.map(StyleProperty.TopLeftRadius(_)),
      style.topRightRadius.map(StyleProperty.TopRightRadius(_)),
      style.bottomRightRadius.map(StyleProperty.BottomRightRadius(_)),
      style.bottomLeftRadius.map(StyleProperty.BottomLeftRadius(_)),
      style.background.map(StyleProperty.Background(_)),
      style.borderColorValue.map(StyleProperty.BorderColor(_)),
      style.textColorValue.map(StyleProperty.TextColor(_)),
      style.textSizeValue.map(StyleProperty.TextSize(_)),
    ).flatten

  /** The commands that change the style of a node from `previous` to `next`. */
  def commands(id: NodeId, previous: Style, next: Style): List[Command] =
    if (previous === next) {
      List.empty
    } else {
      val before    = of(previous)
      val after     = of(next)
      val changed   = after.filterNot(before.toSet.contains)
      val afterName = after.map(_.name).toSet
      val cleared   = before.map(_.name).filterNot(afterName.contains)
      List(
        Option.when(cleared.nonEmpty)(Command.ClearStyle(id, StyleState.Base, cleared)),
        Option.when(changed.nonEmpty)(Command.SetStyle(id, StyleState.Base, changed)),
      ).flatten
    }

}
