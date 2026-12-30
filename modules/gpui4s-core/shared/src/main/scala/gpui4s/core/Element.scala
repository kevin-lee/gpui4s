package gpui4s.core

import cats.{Eq, Functor}
import cats.syntax.all.*

/** A description of a part of the User Interface (UI). It is immutable data.
  *
  * Build it with [[div]], [[text]], [[button]], [[img]], [[svg]], [[textField]], [[virtualList]], [[canvas]], [[popup]],
  * [[menu]], [[tooltip]] and [[memo]].
  *
  * A deep tree can overflow the stack in `==`, `hashCode` and `toString`, because Scala makes them recursive.
  * No code of gpui4s calls them for an element. There is no `Eq` for it, because functions cannot be compared.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum Element[+Msg] {

  /** A container. */
  case Div[+Msg](
    styles: StateStyles,
    handlers: Handlers[Msg],
    focusOptions: FocusOptions,
    children: List[Element[Msg]],
  ) extends Element[Msg], HasStyle

  /** GPUI takes the style of a text from the `div` around it. */
  case Text(content: String)

  /** An image with its own colors. It has the size of the image when the style gives none. */
  case Img[+Msg](
    styles: StateStyles,
    handlers: Handlers[Msg],
    focusOptions: FocusOptions,
    source: ImageSource,
    imageStyle: ImageStyle,
  ) extends Element[Msg], HasStyle

  /** The shape of an SVG image in the text color. It shows nothing when the style gives no size. */
  case Svg[+Msg](
    styles: StateStyles,
    handlers: Handlers[Msg],
    focusOptions: FocusOptions,
    data: ImageBytes,
  ) extends Element[Msg], HasStyle

  /** A field with one line of text that a person can change. It shows `placeholder` while it is empty. */
  case TextField[+Msg](
    styles: StateStyles,
    handlers: Handlers[Msg],
    focusOptions: FocusOptions,
    content: String,
    placeholderText: String,
  ) extends Element[Msg], HasStyle

  /** A container that scrolls and has only the rows near its view. */
  case VirtualList[+Msg](
    styles: StateStyles,
    handlers: Handlers[Msg],
    focusOptions: FocusOptions,
    rowHeight: AbsoluteLength,
    rows: VirtualRows[Msg],
  ) extends Element[Msg], HasStyle

  /** An element with a drawing. The runtime calls `draw` with the size that the window gives it. */
  case Canvas[+Msg](
    styles: StateStyles,
    handlers: Handlers[Msg],
    focusOptions: FocusOptions,
    draw: CanvasSize => List[Paint],
  ) extends Element[Msg], HasStyle

  /** The result of `map`. The runtime applies `f` when it reads a handler, so `map` does not visit the children. */
  case Mapped[A, B](element: Element[A], f: A => B) extends Element[B]

  /** The result of `key`. Only the parent of the element uses the key. */
  case Keyed[+Msg](key: Key, element: Element[Msg]) extends Element[Msg]

  /** The result of [[memo]]. The runtime calls `render` only when it needs a new element. */
  case Memo[D, +Msg](site: MemoSite[D], dependency: D, dependencyEq: Eq[D], render: D => Element[Msg])
      extends Element[Msg]
}
object Element {

  /** Two elements that differ only in the place of a `Mapped` are different data, but they look and behave the same.
    * The laws of `Functor` are true in that sense.
    */
  given elementFunctor: Functor[Element] with {
    override def map[A, B](fa: Element[A])(f: A => B): Element[B] = Element.Mapped(fa, f)
  }

  extension [A](element: Element[A]) {

    /** Changes the type of the messages. */
    def map[B](f: A => B): Element[B] = Element.Mapped(element, f)

    /** Names the element among the children of its parent. An element with a key keeps its node when it moves.
      *
      * The key is an `Int`, a `Long` or a [[Key]], for example `key(todo.id)` or `key(Key("header"))`.
      *
      * It comes last, after the style and the children. The last key of an element wins. A key on the first element of a
      * window has no effect.
      */
    def key[K](key: K)(using toKey: ToKey[K]): Element[A] = Element.Keyed(toKey.toKey(key), element)
  }

  extension [Msg](div: Element.Div[Msg]) {

    /** Adds children after the children that the element has. */
    def apply[B >: Msg](children: Element[B]*): Element.Div[B] =
      new Element.Div(div.styles, div.handlers, div.focusOptions, div.children ++ children.toList)

    /** Sends `msg` when a person wants to close a [[popup]] or a [[menu]]: with Escape, or with a press of a mouse button
      * outside of it. The popup stays open until `view` does not have it any more. Other elements never send it.
      *
      * A press on the element that the popup is in is not outside, because a click there often closes the popup itself. So
      * put the popup into a small element, for example the button that opens it. A press in a popup inside this one is not
      * outside too. For a popup with [[Placement.at]], each press outside of the popup counts.
      *
      * Escape goes to the popup on top, before an action or an `onKeyDown` gets it. While an Input Method Editor (IME) has
      * marked text, the IME gets Escape.
      */
    def onDismiss[B >: Msg](msg: B): Element.Div[B] =
      new Element.Div(div.styles, div.handlers.copy(dismiss = msg.some), div.focusOptions, div.children)
  }

  extension [E[+_], Msg](element: E[Msg])(using interactive: Interactive[E]) {

    /** Sends `msg` for each click. It replaces the handler that the element has. */
    def onClick[B >: Msg](msg: B): E[B] =
      element.onClickWith(_ => msg.some)

    /** Calls `handler` for each click. `None` sends no message. It replaces the handler that the element has. */
    def onClickWith[B >: Msg](handler: ClickEvent => Option[B]): E[B] =
      element.withHandlers(_.copy(click = handler.some))

    /** Sends `msg` when this mouse button goes down over the element. It replaces the handler for all buttons. */
    def onMouseDown[B >: Msg](button: MouseButton, msg: B): E[B] =
      element.onMouseDownWith(event => Option.when(event.button === button)(msg))

    /** Calls `handler` when a mouse button goes down over the element. */
    def onMouseDownWith[B >: Msg](handler: MouseDownEvent => Option[B]): E[B] =
      element.withHandlers(_.copy(mouseDown = handler.some))

    /** Sends `msg` when this mouse button goes up over the element. It replaces the handler for all buttons. */
    def onMouseUp[B >: Msg](button: MouseButton, msg: B): E[B] =
      element.onMouseUpWith(event => Option.when(event.button === button)(msg))

    /** Calls `handler` when a mouse button goes up over the element. The press can have started somewhere else. */
    def onMouseUpWith[B >: Msg](handler: MouseUpEvent => Option[B]): E[B] =
      element.withHandlers(_.copy(mouseUp = handler.some))

    /** Sends a message for each move of the mouse over the element. `update` gets each one, and `view` runs one time for
      * all moves of a frame.
      */
    def onMouseMove[B >: Msg](toMsg: MouseMoveEvent => B): E[B] =
      element.onMouseMoveWith(event => toMsg(event).some)

    def onMouseMoveWith[B >: Msg](handler: MouseMoveEvent => Option[B]): E[B] =
      element.withHandlers(_.copy(mouseMove = handler.some))

    /** Sends a message when the mouse enters the element and when it leaves it. While a mouse button is down that went
      * down over the element, a move of the mouse counts as leaving it. For a different look, use [[hover]].
      */
    def onHover[B >: Msg](toMsg: HoverEvent => B): E[B] =
      element.onHoverWith(event => toMsg(event).some)

    def onHoverWith[B >: Msg](handler: HoverEvent => Option[B]): E[B] =
      element.withHandlers(_.copy(hover = handler.some))

    /** Sends a message for each scroll event over the element. An element scrolls its content without it, with
      * `overflowScroll`. `update` gets each event, and `view` runs one time for all events of a frame.
      */
    def onScroll[B >: Msg](toMsg: ScrollEvent => B): E[B] =
      element.onScrollWith(event => toMsg(event).some)

    def onScrollWith[B >: Msg](handler: ScrollEvent => Option[B]): E[B] =
      element.withHandlers(_.copy(scroll = handler.some))

    /** Sends `msg` when this key goes down with no modifier key, while the element or an element inside it has the focus.
      * A key that a person holds down sends more messages. It replaces the handler for all keys.
      *
      * The shim uses Tab and Shift+Tab to move the focus, so no handler gets them. When the element with the focus has
      * an `onClick`, Enter and Space also click it.
      */
    def onKeyDown[B >: Msg](key: KeyName, msg: B): E[B] =
      element.onKeyDownWith(event => Option.when(isOnly(key, event.keystroke))(msg))

    /** Calls `handler` when a key goes down while the element or an element inside it has the focus. */
    def onKeyDownWith[B >: Msg](handler: KeyDownEvent => Option[B]): E[B] =
      element.withHandlers(_.copy(keyDown = handler.some))

    /** Sends `msg` when this key goes up with no modifier key. It replaces the handler for all keys. */
    def onKeyUp[B >: Msg](key: KeyName, msg: B): E[B] =
      element.onKeyUpWith(event => Option.when(isOnly(key, event.keystroke))(msg))

    /** Calls `handler` when a key goes up while the element or an element inside it has the focus. */
    def onKeyUpWith[B >: Msg](handler: KeyUpEvent => Option[B]): E[B] =
      element.withHandlers(_.copy(keyUp = handler.some))

    /** Sends `msg` when the element gets the focus, also when its window becomes active again. The element needs
      * `focusable`, `tabIndex` or `trackFocus`.
      */
    def onFocus[B >: Msg](msg: B): E[B] =
      element.withHandlers(_.copy(focus = msg.some))

    /** Sends `msg` when the element loses the focus, also when another app becomes active. An element that goes away
      * sends nothing.
      */
    def onBlur[B >: Msg](msg: B): E[B] =
      element.withHandlers(_.copy(blur = msg.some))

    /** Sends `msg` when a person calls `action` with its keys, while the element or an element inside it has the focus. An
      * element inside this one that handles the same action comes first. On the first element of a window, it also works
      * when nothing has the focus. The app connects the keys to the action, see [[KeyBinding]].
      *
      * An element can handle many actions. A second call for the same action replaces the message.
      */
    def onAction[B >: Msg](action: Action, msg: B): E[B] =
      element.withHandlers(handlers => handlers.copy(actions = handlers.actions.updated(action, msg)))

    /** A click can give the focus to the element. */
    def focusable: E[Msg] = element.withFocus(_.focusable)

    /** Tab and a click can give the focus to the element. An element with a smaller index comes first, and elements with
      * the same index have the order of the tree. So 0 is correct for most elements.
      */
    def tabIndex(index: Int): E[Msg] = element.withFocus(_.tabStop(index))

    /** Names the element for `Cmd.focus`, and makes it focusable. A second call replaces the name. */
    def trackFocus(handle: FocusHandle): E[Msg] = element.withFocus(_.tracked(handle))

    /** Merges `style` into the style that the element has while the mouse is over it. */
    def hover(style: Style): E[Msg] =
      element.withStyles(styles => styles.copy(hover = styles.hover |+| style))

    /** Merges `style` into the style that the element has from a press of a mouse button over it until the release. */
    def active(style: Style): E[Msg] =
      element.withStyles(styles => styles.copy(active = styles.active |+| style))

    /** Merges `style` into the style that the element has while it has the focus. The element needs `focusable`,
      * `tabIndex` or `trackFocus`, also for [[inFocus]] and [[focusVisible]].
      */
    def focus(style: Style): E[Msg] =
      element.withStyles(styles => styles.copy(focus = styles.focus |+| style))

    /** Merges `style` into the style that the element has while it has the focus, or is inside an element that has it. */
    def inFocus(style: Style): E[Msg] =
      element.withStyles(styles => styles.copy(inFocus = styles.inFocus |+| style))

    /** Merges `style` into the style that the element has while it has the focus and the last input came from the
      * keyboard. So a click with the mouse does not show it.
      */
    def focusVisible(style: Style): E[Msg] =
      element.withStyles(styles => styles.copy(focusVisible = styles.focusVisible |+| style))

    /** Lets a person drag the element with the left mouse button. A copy of it moves with the mouse, and the element stays
      * where it is. `value` goes to the [[onDrop]] of the element that gets the drop. It replaces an earlier `draggable`.
      *
      * The drag starts after the mouse moved 2 pixels, so a click stays a click. Escape ends it with no drop. The app gets
      * a message only for a drop. The copy shows no rows of a `virtualList`.
      */
    def draggable[A](dragType: DragType[A], value: A): E[Msg] =
      element.withHandlers[Msg](_.copy(drag = DragSource(dragType, value).some))

    /** Sends a message when a person drops an element with this kind on the element:
      * {{{
      * div.onDrop(CardDrag)(id => Msg.Move(id, Column.Done)).dragOver(Style.empty.bg(blue))
      * }}}
      *
      * An element can accept many kinds. A second call for the same kind replaces the handler. When a target is inside
      * another one, the inner one that accepts the kind gets the drop. An element does not accept itself, and not an
      * element that it is in.
      */
    def onDrop[A, B >: Msg](dragType: DragType[A])(toMsg: A => B): E[B] =
      element.onDropWith(dragType)((a, _) => toMsg(a).some)

    /** Calls `handler` for a drop, with the place of the mouse and of the element. `None` sends no message. */
    def onDropWith[A, B >: Msg](dragType: DragType[A])(handler: (A, DropEvent) => Option[B]): E[B] =
      element.withHandlers { handlers =>
        val others = handlers.drops.filterNot(_.dragType.isSame(dragType))
        handlers.copy(drops = others ::: List(DropHandler(dragType, handler)))
      }

    /** Merges `style` into the style that the element has while a person drags something over it that it accepts. A size, a
      * padding and the other values that change the layout have no effect here, but colors and the opacity do. An element
      * has no `hover` style during a drag.
      */
    def dragOver(style: Style): E[Msg] =
      element.withStyles(styles => styles.copy(dragOver = styles.dragOver |+| style))

    /** Moves a changed value of the style to its new value in this time, with no message and no call of `view`:
      * {{{
      * div.w(model.width).opacity(model.opacity).transition(200.ms, Easing.EaseOut)
      * }}}
      *
      * It moves colors, the opacity and lengths: sizes, padding, margins, gaps, borders, corners and the size of the
      * text. The old and the new length need the same unit. All other changes jump, for example from a length in pixels to
      * `auto`. A background, a border, a padding, a margin, a gap, a corner and an opacity that come or go move too.
      *
      * It uses only the style of the element itself, not the ones of `hover`, `active` and the focus. The first frame of an
      * element has no movement, so use [[animate]] for an element that appears. A change during a movement goes on from the
      * place where the value is.
      */
    def transition(duration: Millis, easing: Easing): E[Msg] =
      element.withPresentation(_.copy(transition = Transition(duration, easing).some))

    /** Moves the element from one style to another one time, when it shows for the first time:
      * {{{
      * card.animate(Style.empty.opacity(Opacity(0f)), Style.empty.opacity(Opacity(1f)), 200.ms, Easing.EaseOut)
      * }}}
      *
      * It moves the same properties as [[transition]]. While it runs, and after it, its values win over the style of the
      * element. A property that only one of the 2 styles has moves from or to the value of the element. It starts again
      * when `view` gives a different animation. An element has at most one animation, the last one.
      */
    def animate(from: Style, to: Style, duration: Millis, easing: Easing): E[Msg] =
      element.animateRepeated(from, to, duration, easing, Repeat.Once)

    /** Is [[animate]] with an animation that can repeat until `view` takes it away. The window then draws each frame. */
    def animateRepeated(from: Style, to: Style, duration: Millis, easing: Easing, repeat: Repeat): E[Msg] =
      element.withPresentation(_.copy(animation = Animation(from, to, duration, easing, repeat).some))

    private def withPresentation(change: Presentation => Presentation): E[Msg] =
      element.withStyles(styles => styles.copy(presentation = change(styles.presentation)))

    private def withHandlers[B >: Msg](change: Handlers[B] => Handlers[B]): E[B] =
      interactive.withParts(element)(
        interactive.styles(element),
        change(interactive.handlers(element)),
        interactive.focusOptions(element),
      )

    private def withStyles(change: StateStyles => StateStyles): E[Msg] =
      interactive.withParts(element)(
        change(interactive.styles(element)),
        interactive.handlers(element),
        interactive.focusOptions(element),
      )

    private def withFocus(change: FocusOptions => FocusOptions): E[Msg] =
      interactive.withParts(element)(
        interactive.styles(element),
        interactive.handlers(element),
        change(interactive.focusOptions(element)),
      )
  }

  extension [Msg](img: Element.Img[Msg]) {

    /** Says how the image gets the size of the element. The default is [[ObjectFit.Contain]]. */
    def objectFit(objectFit: ObjectFit): Element.Img[Msg] =
      new Element.Img(
        img.styles,
        img.handlers,
        img.focusOptions,
        img.source,
        img.imageStyle.copy(objectFit = objectFit),
      )

    /** Shows the image with no colors. */
    def grayscale: Element.Img[Msg] =
      new Element.Img(
        img.styles,
        img.handlers,
        img.focusOptions,
        img.source,
        img.imageStyle.copy(colors = ImageColors.Grayscale),
      )
  }

  extension [Msg](field: Element.TextField[Msg]) {

    /** Sends a message with the whole text for each change of a person: typing, deleting, a paste, a cut and undo. It
      * also comes for text of an Input Method Editor (IME) that is not finished, for example `ㅎ`, `하` and `한`.
      */
    def onTextChanged[B >: Msg](toMsg: String => B): Element.TextField[B] =
      field.onTextChangedWith(text => toMsg(text).some)

    /** Calls `handler` for each change of a person. */
    def onTextChangedWith[B >: Msg](handler: String => Option[B]): Element.TextField[B] =
      field.copy(handlers = field.handlers.copy(textChanged = handler.some))

    /** The text that an empty field shows, with the text color of the field at half opacity. */
    def placeholder(text: String): Element.TextField[Msg] = field.copy(placeholderText = text)
  }

  private def isOnly(key: KeyName, keystroke: Keystroke): Boolean =
    keystroke.key === key && keystroke.modifiers.isEmpty

}

/** A container with no style, no handler and no children. */
val div: Element.Div[Nothing] =
  new Element.Div(StateStyles.empty, Handlers.none, FocusOptions.none, List.empty)

/** A `div` that shows over all other elements of the window, next to the element that it is in. It is open when `view` has
  * it, so the model decides that:
  * {{{
  * val more = button("More").onClick(Msg.ToggleMenu)
  * if (model.isOpen) more(popup(Placement.below).onDismiss(Msg.CloseMenu).bg(white)(text("Hello"))) else more
  * }}}
  *
  * It takes no space in the layout, and no container cuts it off. It is as large as its content when the style gives no
  * size. The mouse does not reach what is below it. It has the text style of the element that it is in.
  *
  * It leaves the focus where it is, so a person can type into a text field while it is open. When it goes away with the
  * focus in it, the element that had the focus before gets it back.
  *
  * A popup inside another popup is on top of it, and also on top of a later popup with fewer popups around it. Of 2
  * popups with the same number of popups around them, the later one is on top.
  *
  * As the first element of a window, it is a popup of a `div` that the runtime puts around it. As a row of a
  * `virtualList`, it is a normal `div`.
  */
def popup(placement: Placement): Element.Div[Nothing] = layered(Layer.Popup(placement))

/** A [[popup]] whose keys the shim handles, with no message:
  * {{{
  * menu(Placement.below).onDismiss(Msg.CloseMenu)(
  *   menuItem("Rename").onClick(Msg.Rename(card.id)),
  *   menuItem("Remove").onClick(Msg.Remove(card.id)),
  * )
  * }}}
  *
  * It takes the focus when it opens, and the element that had the focus before gets it back when the menu goes away. Up,
  * Down, Home, End, Tab and Shift+Tab go from item to item, and Enter and Space click the item. An item is each element in
  * the menu that can have the focus. A text field in the menu keeps the keys that it uses.
  *
  * An item does not close the menu by itself. The `update` for its message does it.
  */
def menu(placement: Placement): Element.Div[Nothing] = layered(Layer.Menu(placement))

/** An item of a [[menu]]: a `div` with a text that can have the focus. It has no style. Use [[Element.focus]] to show which
  * item has the focus.
  */
def menuItem(label: String): Element.Div[Nothing] = button(label).focusable

/** A `div` that shows at the mouse, half a second after the mouse stopped over the element that it is in, with no message:
  * {{{
  * button("Save")(tooltip.bg(black).textColor(white).p(4.px)(text("Command+S")))
  * }}}
  *
  * It goes away when the mouse leaves the element or a person presses a button. A person cannot click it. An element has at
  * most one tooltip, the first one.
  *
  * As the first element of a window, it is the tooltip of a `div` that the runtime puts around it. As a row of a
  * `virtualList`, it is a normal `div` that always shows. For a tooltip of a row, put it inside the row.
  */
val tooltip: Element.Div[Nothing] = layered(Layer.Tooltip)

private def layered(layer: Layer): Element.Div[Nothing] =
  new Element.Div(
    StateStyles.empty.copy(presentation = Presentation.default.copy(layer = layer)),
    Handlers.none,
    FocusOptions.none,
    List.empty,
  )

/** An image with its own colors, from its bytes or from an address. All elements with the same image share its memory, and
  * the memory is free again when no element shows it.
  *
  * It has the size of the image when the style gives none. It is empty while the image loads. When the image cannot show,
  * for example because its bytes are broken, it stays empty, and `onError` gets the problem one time.
  *
  * It also shows an SVG, but not sharp when it is larger than the size in the file. For an icon with one color, use
  * [[svg]].
  */
def img(source: ImageSource): Element.Img[Nothing] =
  new Element.Img(StateStyles.empty, Handlers.none, FocusOptions.none, source, ImageStyle.default)

/** The shape of an SVG image, painted in the text color of the element or of an element around it. The colors of the file
  * do not show. It is sharp in each size, and it shows nothing without a size:
  * {{{
  * svg(icon).size(16.px).textColor(blue).hover(Style.empty.textColor(red))
  * }}}
  */
def svg(data: ImageBytes): Element.Svg[Nothing] =
  new Element.Svg(StateStyles.empty, Handlers.none, FocusOptions.none, data)

/** A field with one line of text that a person can change. The app owns the text, so the field always shows `content`:
  * {{{
  * textField(model.draft)
  *   .placeholder("New task")
  *   .onTextChanged(Msg.DraftChanged(_))
  *   .onKeyDown(KeyName.Enter, Msg.Add)
  * }}}
  *
  * `update` must put the new text into the model. It can also change the text, for example remove letters from a number,
  * and an empty text in the model clears the field. A field without `onTextChanged` does not change. The field shows each
  * typed character before `update` gets it, so a slow `update` or `view` loses no character. While an Input Method
  * Editor (IME) has text that is not finished, a different text of the model waits.
  *
  * A click and the Tab key give the focus to the field. The keys that it uses, for example the letters, Backspace and the
  * arrows, go to no `onKeyDown`, also not to the ones of the elements around it. Enter and Escape do.
  *
  * It fills the width that it gets. In a row, it needs a width or `flexGrow`. A line break in the text shows as a space.
  */
def textField(content: String): Element.TextField[Nothing] =
  new Element.TextField(StateStyles.empty, Handlers.none, FocusOptions.none.tabStop(0), content, "")

/** A list that scrolls, for many rows. The app gives all items, and the runtime calls `row` only for the ones near the
  * view:
  * {{{
  * virtualList(model.people, 32.px)(_.id)(personRow).h(400.px)
  * }}}
  *
  * The list needs a limit for its height, for example `h`, or `flexGrow` in a column with a limit. Without one, it is as
  * high as all rows, and then all rows are near the view.
  *
  * All rows have the height `rowHeight`. A row that is higher is cut off, and a height below 1 pixel counts as 1 pixel.
  * Each row has the full width. `size(Fraction(1f))` makes an element fill its row.
  *
  * `key` names each row, as the method `key` of an element does. So a row keeps its nodes when it moves in the list.
  *
  * A row that leaves the view loses its nodes, and with them for example the scroll offset of an element in it. When it
  * comes back, `row` makes it again from the item. A row stays while it has the focus, and after a person used a text field
  * in it, until the app removes its item. So the text field keeps its cursor and undo, and a person can type while the row
  * is outside the view. `Cmd.focus` finds only an element of a row that is near the view, or that stays.
  *
  * `row` runs while the window draws, so a slow one makes the scroll slow. `items` needs a fast access by index, as a
  * `Vector` has.
  */
@SuppressWarnings(Array("org.wartremover.warts.SeqApply")) // The runtime uses only the indexes of the items.
def virtualList[A, H, K, Msg](items: IndexedSeq[A], rowHeight: H)(key: A => K)(row: A => Element[Msg])(
  using toAbsoluteLength: ToAbsoluteLength[H],
  toKey: ToKey[K],
): Element.VirtualList[Msg] =
  new Element.VirtualList(
    StateStyles.empty,
    Handlers.none,
    FocusOptions.none,
    rowHeight.toAbsoluteLength,
    VirtualRows(items.length, index => toKey.toKey(key(items(index))), index => row(items(index))),
  )

/** A drawing of rectangles, paths and texts, for example a chart. A later one shows over an earlier one:
  * {{{
  * canvas { size =>
  *   val bar = size.width / 2f
  *   List(
  *     Paint.rect(0f, 0f, bar, size.height).bg(green).rounded(4f),
  *     Paint.stroke(Path.line(0f, 0f, size.width, size.height), 2f, red),
  *     Paint.text("50 %", bar, 4f).center,
  *   )
  * }.w(200.px).h(40.px)
  * }}}
  *
  * It has no size of its own, so it needs one from its style or from its parent. Nothing shows outside of it. The clicks go
  * to the whole element, also where the drawing has nothing.
  *
  * The runtime calls `draw` when the canvas shows for the first time, when its size changes, and after each `view`. The
  * drawing crosses to the window only when it is different. `draw` can run while the window draws, so a slow one makes the
  * window slow. A place more than 1000000 pixels away from the canvas counts as 1000000 pixels.
  */
def canvas(draw: CanvasSize => List[Paint]): Element.Canvas[Nothing] =
  new Element.Canvas(StateStyles.empty, Handlers.none, FocusOptions.none, draw)

def text(content: String): Element[Nothing] = Element.Text(content)

/** An element that the runtime builds again only when `dependency` changes.
  *
  * When the dependency is equal to the one before, at the same place of the tree, the runtime does not call `render` and
  * keeps the nodes and the handlers. The same place is the same position, or the same key in the same parent.
  *
  * `render` must use only its dependency. When it captures another value, a change of that value does not show.
  * A `map` around the memo always uses the newest function.
  *
  * A key inside the result of `render` has no effect, so the key goes around the memo:
  * `memo(todo)(row).key(todo.id)`.
  */
def memo[D, Msg](dependency: D)(render: D => Element[Msg])(using eq: Eq[D], site: MemoSite[D]): Element[Msg] =
  Element.Memo(site, dependency, eq, render)

/** A `div` with a text. It has no style, so the app decides how it looks. */
def button(label: String): Element.Div[Nothing] = div(text(label))
