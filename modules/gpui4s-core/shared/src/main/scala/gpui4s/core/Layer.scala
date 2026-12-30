package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}

/** The side of an element where its popup shows. */
enum Side derives Eq, Show {
  case Below
  case Above
  case Right
  case Left
}

/** Which edges of a popup and its element are in one line. For a popup below or above its element, `Start` is the left
  * edge. For a popup at the right or at the left, it is the top edge.
  */
enum Alignment derives Eq, Show {
  case Start
  case Center
  case End
}

/** Where a popup shows. A popup that does not fit goes to the other side of its element, or moves into the window.
  *
  * {{{
  * popup(Placement.below)
  * popup(Placement.above.center.gap(8.px))
  * menu(Placement.at(event.position))
  * }}}
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
enum Placement derives Eq, Show {

  /** Next to the element that the popup is in.
    *
    * @param space the space between the element and the popup
    */
  case Beside(side: Side, alignment: Alignment, space: Pixels)

  /** With its top left corner at a place in the window, for example where a person pressed the mouse. */
  case At(position: Position)
}
object Placement {

  private def beside(side: Side): Placement = Placement.Beside(side, Alignment.Start, Pixels(4f))

  val below: Placement = beside(Side.Below)
  val above: Placement = beside(Side.Above)
  val right: Placement = beside(Side.Right)
  val left: Placement  = beside(Side.Left)

  def at(position: Position): Placement = Placement.At(position)

  extension (placement: Placement) {

    /** The center of the popup is at the center of the element. */
    def center: Placement = placement.align(Alignment.Center)

    /** The right edges, or the bottom edges, are in one line. */
    def end: Placement = placement.align(Alignment.End)

    /** The space between the element and the popup. It is 4 pixels when the app does not say it. */
    def gap(space: Pixels): Placement = placement match {
      case Placement.Beside(side, alignment, _) => Placement.Beside(side, alignment, space)
      case Placement.At(_) => placement
    }

    private def align(alignment: Alignment): Placement = placement match {
      case Placement.Beside(side, _, space) => Placement.Beside(side, alignment, space)
      case Placement.At(_) => placement
    }
  }
}

/** How a `div` shows: in the layout of its parent, or over all other elements. The functions [[popup]], [[menu]] and
  * [[tooltip]] set it.
  */
enum Layer derives Eq, Show {
  case InLayout
  case Popup(placement: Placement)
  case Menu(placement: Placement)
  case Tooltip
}

/** How the backend shows an element, in addition to its styles.
  *
  * @param transition how a changed value of the base style moves to its new value. With `None`, it jumps
  */
final case class Presentation(layer: Layer, transition: Option[Transition], animation: Option[Animation])
    derives Eq,
      Show
object Presentation {
  val default: Presentation = Presentation(Layer.InLayout, none, none)
}
