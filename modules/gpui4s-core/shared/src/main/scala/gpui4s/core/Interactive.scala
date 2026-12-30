package gpui4s.core

/** An element with styles, handlers and the focus: a `div`, an `img`, an `svg`, a `textField`, a
  * `virtualList` or a `canvas`.
  *
  * The methods that use it are in [[Element]], for example `onClick`, `hover` and `tabIndex`.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
trait Interactive[E[+_]] {
  def styles[Msg](element: E[Msg]): StateStyles
  def handlers[Msg](element: E[Msg]): Handlers[Msg]
  def focusOptions[Msg](element: E[Msg]): FocusOptions

  /** Replaces the 3 parts, and keeps the content of the element. The content of a `div` can have messages too. */
  def withParts[A, B >: A](element: E[A])(
    styles: StateStyles,
    handlers: Handlers[B],
    focusOptions: FocusOptions,
  ): E[B]
}
object Interactive {

  given interactiveDiv: Interactive[Element.Div] with {
    override def styles[Msg](element: Element.Div[Msg]): StateStyles        = element.styles
    override def handlers[Msg](element: Element.Div[Msg]): Handlers[Msg]    = element.handlers
    override def focusOptions[Msg](element: Element.Div[Msg]): FocusOptions = element.focusOptions

    override def withParts[A, B >: A](element: Element.Div[A])(
      styles: StateStyles,
      handlers: Handlers[B],
      focusOptions: FocusOptions,
    ): Element.Div[B] = new Element.Div(styles, handlers, focusOptions, element.children)
  }

  given interactiveImg: Interactive[Element.Img] with {
    override def styles[Msg](element: Element.Img[Msg]): StateStyles        = element.styles
    override def handlers[Msg](element: Element.Img[Msg]): Handlers[Msg]    = element.handlers
    override def focusOptions[Msg](element: Element.Img[Msg]): FocusOptions = element.focusOptions

    override def withParts[A, B >: A](element: Element.Img[A])(
      styles: StateStyles,
      handlers: Handlers[B],
      focusOptions: FocusOptions,
    ): Element.Img[B] = new Element.Img(styles, handlers, focusOptions, element.source, element.imageStyle)
  }

  given interactiveSvg: Interactive[Element.Svg] with {
    override def styles[Msg](element: Element.Svg[Msg]): StateStyles        = element.styles
    override def handlers[Msg](element: Element.Svg[Msg]): Handlers[Msg]    = element.handlers
    override def focusOptions[Msg](element: Element.Svg[Msg]): FocusOptions = element.focusOptions

    override def withParts[A, B >: A](element: Element.Svg[A])(
      styles: StateStyles,
      handlers: Handlers[B],
      focusOptions: FocusOptions,
    ): Element.Svg[B] = new Element.Svg(styles, handlers, focusOptions, element.data)
  }

  given interactiveTextField: Interactive[Element.TextField] with {
    override def styles[Msg](element: Element.TextField[Msg]): StateStyles        = element.styles
    override def handlers[Msg](element: Element.TextField[Msg]): Handlers[Msg]    = element.handlers
    override def focusOptions[Msg](element: Element.TextField[Msg]): FocusOptions = element.focusOptions

    override def withParts[A, B >: A](element: Element.TextField[A])(
      styles: StateStyles,
      handlers: Handlers[B],
      focusOptions: FocusOptions,
    ): Element.TextField[B] =
      new Element.TextField(styles, handlers, focusOptions, element.content, element.placeholderText)
  }

  given interactiveVirtualList: Interactive[Element.VirtualList] with {
    override def styles[Msg](element: Element.VirtualList[Msg]): StateStyles        = element.styles
    override def handlers[Msg](element: Element.VirtualList[Msg]): Handlers[Msg]    = element.handlers
    override def focusOptions[Msg](element: Element.VirtualList[Msg]): FocusOptions = element.focusOptions

    override def withParts[A, B >: A](element: Element.VirtualList[A])(
      styles: StateStyles,
      handlers: Handlers[B],
      focusOptions: FocusOptions,
    ): Element.VirtualList[B] =
      new Element.VirtualList(styles, handlers, focusOptions, element.rowHeight, element.rows)
  }

  given interactiveCanvas: Interactive[Element.Canvas] with {
    override def styles[Msg](element: Element.Canvas[Msg]): StateStyles        = element.styles
    override def handlers[Msg](element: Element.Canvas[Msg]): Handlers[Msg]    = element.handlers
    override def focusOptions[Msg](element: Element.Canvas[Msg]): FocusOptions = element.focusOptions

    override def withParts[A, B >: A](element: Element.Canvas[A])(
      styles: StateStyles,
      handlers: Handlers[B],
      focusOptions: FocusOptions,
    ): Element.Canvas[B] = new Element.Canvas(styles, handlers, focusOptions, element.draw)
  }

}
