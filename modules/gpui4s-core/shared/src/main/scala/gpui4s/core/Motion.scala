package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}
import refined4s.*
import refined4s.modules.cats.derivation.*
import refined4s.types.all.*

/** A time in milliseconds. It is 0 or more.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
type Millis = Millis.Type
object Millis extends InlinedNumericMin[Int], CatsEqShow[Int] {
  override inline def minValue: Int = 0
}

extension (number: Int) {

  /** A time in milliseconds. A negative number gives 0. */
  def ms: Millis = Millis.unsafeFrom(number.max(0))
}

/** How fast a value changes between the start and the end of a movement. */
enum Easing derives Eq, Show {

  /** With the same speed. */
  case Linear

  /** Slow at the start. */
  case EaseIn

  /** Slow at the end. It is a good choice for something that appears or that answers a click. */
  case EaseOut

  /** Slow at the start and at the end. */
  case EaseInOut
}

/** How often an animation runs. */
enum Repeat derives Eq, Show {

  /** One time. The element then keeps the style of the end. */
  case Once

  /** Again and again from the start. */
  case Loop

  /** To the end, back to the start, and so on. */
  case Alternate
}

/** How a changed value of a style moves to its new value. */
final case class Transition(duration: Millis, easing: Easing) derives Eq, Show

/** A movement that starts when the element shows for the first time. */
final case class Animation(from: Style, to: Style, duration: Millis, easing: Easing, repeat: Repeat) derives Eq, Show
