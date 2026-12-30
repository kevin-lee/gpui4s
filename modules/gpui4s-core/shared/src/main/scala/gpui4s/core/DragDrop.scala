package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** A kind of thing that a person can drag, with the type of its value:
  * {{{
  * val CardDrag: DragType[Int] = DragType("card")
  *
  * button(card.title).draggable(CardDrag, card.id)
  * div.onDrop(CardDrag)(id => Msg.Move(id, Column.Done))
  * }}}
  *
  * Make one `val` for each kind. 2 calls of `DragType` give 2 different kinds, also with the same name, because they can
  * have values of different types. The runtime reports a drop between 2 kinds with the same name as an error.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
final class DragType[A] private (val name: String) {
  override def toString: String = s"DragType($name)"
}
object DragType {
  def apply[A](name: String): DragType[A] = new DragType[A](name)

  /** Files and folders that a person drags into the window from another app, for example from the Finder:
    * {{{
    * div.onDrop(DragType.files)(files => Msg.Open(files))
    * }}}
    *
    * It works only on the desktop. In a browser no such drop arrives, and `onError` gets
    * `RuntimeError.NotSupported` one time.
    *
    * GPUI gives each path as text. When the path is not valid Unicode, the text has the replacement character `\uFFFD`,
    * and it does not open the file.
    */
  val files: DragType[List[FilePath]] = new DragType("gpui4s.files")

  extension (dragType: DragType[?]) {

    /** Only the same object is the same kind. */
    @SuppressWarnings(Array("org.wartremover.warts.Equals"))
    def isSame(other: DragType[?]): Boolean = dragType eq other
  }
}

/** What an element is while a person drags it. */
final case class DragSource[A](dragType: DragType[A], value: A)

/** The place and the size of something in the window. */
final case class Bounds(origin: Position, width: Pixels, height: Pixels) derives Eq, Show

/** A person dropped an element on another one.
  *
  * @param position where the mouse is in the window
  * @param target   where the element is that got the drop. With `position`, an app can decide for example if a card goes
  *                 before or after another one
  */
final case class DropEvent(position: Position, target: Bounds, modifiers: Set[ModifierKey]) derives Eq, Show

/** What an element does with a drop of one kind. */
final case class DropHandler[A, +Msg](dragType: DragType[A], receive: (A, DropEvent) => Option[Msg])
object DropHandler {

  extension [A, Msg](dropHandler: DropHandler[A, Msg]) {
    def map[B](f: Msg => B): DropHandler[A, B] =
      DropHandler(dropHandler.dragType, (a, event) => dropHandler.receive(a, event).map(f))

    /** The message for a drop of `source`. The first `None` means that the source has another kind.
      *
      * The cast is correct, because the 2 kinds are the same object, and a kind has only one type.
      */
    @SuppressWarnings(Array("org.wartremover.warts.AsInstanceOf"))
    def accept(source: DragSource[?], event: DropEvent): Option[Option[Msg]] =
      Option.when(source.dragType.isSame(dropHandler.dragType))(
        dropHandler.receive(source.value.asInstanceOf[A], event) // scalafix:ok
      )
  }
}
