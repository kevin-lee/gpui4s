package gpui4s.core

import cats.{Eq, Functor}
import cats.syntax.all.*

/** A description of a part of the User Interface (UI). It is immutable data.
  *
  * Build it with [[div]], [[text]], [[button]] and [[memo]].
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
