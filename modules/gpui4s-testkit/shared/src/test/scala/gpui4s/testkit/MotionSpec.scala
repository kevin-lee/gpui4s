package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

/** Transitions and animations: which commands cross. The Rust tests check how the values move.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object MotionSpec extends Properties {

  override def tests: List[Test] = List(
    property("a time is never negative", testMillis),
    example("a changed style with a transition crosses one time, and the shim does the rest", testTransition),
    example("an animation crosses when it is new or different, and when it goes away", testAnimation),
    example("each kind of element with a style can move", testKinds),
    example("a transition keeps the layer and the animation of an element", testKeep),
  )

  def testMillis: Property =
    for {
      number <- Gen.int(Range.linearFrom(0, Int.MinValue, Int.MaxValue)).log("number")
    } yield number.ms.value ==== number.max(0)

  private val hidden: Style = Style.empty.opacity(Opacity(0f))
  private val shown: Style  = Style.empty.opacity(Opacity(1f))

  /** The commands of the update from one element to the next, in a `div`. */
  private def update(from: Element[Int], to: Element[Int]): List[Command] =
    RenderedTree.update(RenderedTree.create(div(from)).tree, div(to)).commands

  def testTransition: Result = {
    def box(width: Int): Element[Int] = div.w(width.px).transition(200.ms, Easing.EaseIn)
    val first                         = RenderedTree.create(div(box(10))).commands.collect {
      case Command.SetTransition(_, transition) => transition
    }
    Result.all(
      List(
        first ==== List(Transition(200.ms, Easing.EaseIn).some),
        update(box(10), box(20)) match {
          case Command.SetStyle(_, StyleState.Base, properties) :: Nil =>
            properties.map(_.name) ==== List(StylePropertyName.Width)
          case other => Result.failure.log(other.show)
        },
        update(box(10), box(10)) ==== List.empty,
        update(box(10), div.w(10.px)).collect { case Command.SetTransition(_, transition) => transition } ====
          List(none[Transition]),
      )
    )
  }

  def testAnimation: Result = {
    def moved(time: Int): Element[Int]                             = div.animate(hidden, shown, time.ms, Easing.Linear)
    def sent(commands: List[Command]): List[Option[(Int, Repeat)]] = commands.collect {
      case Command.SetAnimation(_, animation) => animation.map(value => (value.duration.value, value.repeat))
    }
    val again: Element[Int] = div.animateRepeated(hidden, shown, 100.ms, Easing.Linear, Repeat.Alternate)
    Result.all(
      List(
        sent(RenderedTree.create(div(moved(100))).commands) ==== List((100, Repeat.Once).some),
        update(moved(100), moved(100)) ==== List.empty,
        sent(update(moved(100), moved(200))) ==== List((200, Repeat.Once).some),
        sent(update(moved(100), again)) ==== List((100, Repeat.Alternate).some),
        sent(update(moved(100), div)) ==== List(none[(Int, Repeat)]),
      )
    )
  }

  def testKinds: Result = {
    val icon                         = ImageBytes.ofText("<svg/>")
    val elements: List[Element[Int]] = List(
      div.transition(1.ms, Easing.Linear),
      textField("").transition(1.ms, Easing.Linear),
      svg(icon).transition(1.ms, Easing.Linear),
      img(ImageSource.uri("a")).transition(1.ms, Easing.Linear),
      virtualList(Vector(1), 20.px)(identity)(_ => text("a")).transition(1.ms, Easing.Linear),
    )
    Result.all(elements.map { element =>
      RenderedTree.create(div(element)).commands.count {
        case Command.SetTransition(_, Some(_)) => true
        case _ => false
      } ==== 1
    })
  }

  def testKeep: Result = {
    val popped = popup(Placement.below).animate(hidden, shown, 100.ms, Easing.Linear).transition(50.ms, Easing.Linear)
    popped.styles.presentation match {
      case Presentation(layer, transition, animation) =>
        Result.all(
          List(
            layer ==== Layer.Popup(Placement.below),
            transition ==== Transition(50.ms, Easing.Linear).some,
            animation.map(_.duration) ==== 100.ms.some,
          )
        )
    }
  }

}
