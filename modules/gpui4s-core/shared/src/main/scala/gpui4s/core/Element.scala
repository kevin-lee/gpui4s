package gpui4s.core

import cats.Functor
import cats.syntax.all.*

/** A description of a part of the User Interface (UI). It is immutable data.
  *
  * Build it with [[div]], [[text]] and [[button]].
  *
  * A deep tree can overflow the stack in `==`, `hashCode` and `toString`, because Scala makes them recursive.
  * No code of gpui4s calls them for an element. There is no `Eq` for it, because functions cannot be compared.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum Element[+Msg] {

  /** A container. `clickHandler` is `None` when the element does not listen to clicks. */
  case Div[+Msg](style: Style, clickHandler: Option[ClickEvent => Option[Msg]], children: List[Element[Msg]])
      extends Element[Msg],
      HasStyle

  /** GPUI takes the style of a text from the `div` around it. */
  case Text(content: String)

  /** The result of `map`. The runtime applies `f` when it reads a handler, so `map` does not visit the children. */
  case Mapped[A, B](element: Element[A], f: A => B) extends Element[B]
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
  }

  extension [Msg](div: Element.Div[Msg]) {

    /** Adds children after the children that the element has. */
    def apply[B >: Msg](children: Element[B]*): Element.Div[B] =
      new Element.Div(div.style, div.clickHandler, div.children ++ children.toList)

    /** Sends `msg` for each click. It replaces the handler that the element has. */
    def onClick[B >: Msg](msg: B): Element.Div[B] =
      new Element.Div(div.style, ((_: ClickEvent) => msg.some).some, div.children)

    /** Calls `handler` for each click. `None` sends no message. It replaces the handler that the element has. */
    def onClickWith[B >: Msg](handler: ClickEvent => Option[B]): Element.Div[B] =
      new Element.Div(div.style, handler.some, div.children)
  }

}

/** A container with no style, no handler and no children. */
val div: Element.Div[Nothing] = new Element.Div(Style.empty, none, List.empty)

def text(content: String): Element[Nothing] = Element.Text(content)

/** A `div` with a text. It has no style, so the app decides how it looks. */
def button(label: String): Element.Div[Nothing] = div(text(label))
