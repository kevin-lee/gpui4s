package gpui4s.core

/** What an element does for each kind of event. It does not listen to an event with `None`.
  *
  * The result `None` of a handler sends no message. `focus`, `blur` and `dismiss` have the message itself, because
  * these events have no data. Only a `textField` has a `textChanged`. `drag` says what
  * the element is while a person drags it, and `drops` has one handler for each kind that it accepts.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class Handlers[+Msg](
  click: Option[ClickEvent => Option[Msg]],
  mouseDown: Option[MouseDownEvent => Option[Msg]],
  mouseUp: Option[MouseUpEvent => Option[Msg]],
  mouseMove: Option[MouseMoveEvent => Option[Msg]],
  hover: Option[HoverEvent => Option[Msg]],
  scroll: Option[ScrollEvent => Option[Msg]],
  keyDown: Option[KeyDownEvent => Option[Msg]],
  keyUp: Option[KeyUpEvent => Option[Msg]],
  focus: Option[Msg],
  blur: Option[Msg],
  textChanged: Option[String => Option[Msg]],
  actions: Map[Action, Msg],
  dismiss: Option[Msg],
  drag: Option[DragSource[?]],
  drops: List[DropHandler[?, Msg]],
)
object Handlers {

  val none: Handlers[Nothing] =
    Handlers(None, None, None, None, None, None, None, None, None, None, None, Map.empty, None, None, List.empty)

  extension [A](handlers: Handlers[A]) {
    def isEmpty: Boolean = handlers match {
      case Handlers(None, None, None, None, None, None, None, None, None, None, None, actions, None, None, Nil) =>
        actions.isEmpty
      case Handlers(_, _, _, _, _, _, _, _, _, _, _, _, _, _, _) => false
    }

    def map[B](f: A => B): Handlers[B] =
      if (handlers.isEmpty) {
        none
      } else {
        Handlers(
          click = handlers.click.map(_.andThen(_.map(f))),
          mouseDown = handlers.mouseDown.map(_.andThen(_.map(f))),
          mouseUp = handlers.mouseUp.map(_.andThen(_.map(f))),
          mouseMove = handlers.mouseMove.map(_.andThen(_.map(f))),
          hover = handlers.hover.map(_.andThen(_.map(f))),
          scroll = handlers.scroll.map(_.andThen(_.map(f))),
          keyDown = handlers.keyDown.map(_.andThen(_.map(f))),
          keyUp = handlers.keyUp.map(_.andThen(_.map(f))),
          focus = handlers.focus.map(f),
          blur = handlers.blur.map(f),
          textChanged = handlers.textChanged.map(_.andThen(_.map(f))),
          actions = handlers.actions.map { case (action, msg) => action -> f(msg) },
          dismiss = handlers.dismiss.map(f),
          drag = handlers.drag,
          drops = handlers.drops.map(_.map(f)),
        )
      }
  }
}
