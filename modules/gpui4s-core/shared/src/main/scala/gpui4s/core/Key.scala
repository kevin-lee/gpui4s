package gpui4s.core

import cats.syntax.all.*
import cats.{Eq, Show}
import refined4s.types.all.NonEmptyString

/** The name of an element among the children of one parent. An element with a key keeps its node when it moves.
  *
  * Use it with the method `key` of an element, for example `row(todo).key(todo.id)`.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum Key {
  case Text(value: NonEmptyString)
  case Number(value: Long)
}
object Key {

  /** The compiler checks that the text is not empty. For a calculated text, use [[from]]. */
  inline def apply(inline text: String): Key = Key.Text(NonEmptyString(text))

  /** It is a `Left` when the text is empty. */
  def from(text: String): Either[String, Key] = NonEmptyString.from(text).map(Key.Text(_))

  /* The equality of Scala is correct here, because both values are a `String` or a `Long`. */
  given keyEq: Eq[Key] = Eq.fromUniversalEquals

  /** A text has quotation marks, so that `"1"` and `1` look different. */
  given keyShow: Show[Key] = Show.show {
    case Key.Text(value) => s"\"${value.value}\""
    case Key.Number(value) => value.show
  }

}

/** A type whose values can be a [[Key]]. An app can add an instance for its own type of an ID.
  *
  * There is no instance for `String`, because a text can be empty.
  */
trait ToKey[A] {
  def toKey(a: A): Key
}
object ToKey {
  given toKeyKey: ToKey[Key] with {
    override def toKey(a: Key): Key = a
  }

  given toKeyInt: ToKey[Int] with {
    override def toKey(a: Int): Key = Key.Number(a.toLong)
  }

  given toKeyLong: ToKey[Long] with {
    override def toKey(a: Long): Key = Key.Number(a)
  }
}
