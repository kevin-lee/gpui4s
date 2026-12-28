package gpui4s.core

import cats.derived.*
import cats.{Eq, Show}

/** How an element puts its children in its area.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum Display derives Eq, Show {
  case Block
  case Flex

  /** The element and its children do not show and take no space. */
  case None
}

/** The direction of the main axis of a flex container. */
enum FlexDirection derives Eq, Show {
  case Row
  case Column
  case RowReverse
  case ColumnReverse
}

/** If the items of a flex container can go to more than one line. */
enum FlexWrap derives Eq, Show {
  case NoWrap
  case Wrap
  case WrapReverse
}

/** How items are aligned on the cross axis. A container uses it for its items, and an item for itself. */
enum AlignItems derives Eq, Show {
  case Start
  case End
  case FlexStart
  case FlexEnd
  case Center
  case Baseline
  case Stretch
}

/** How the space around lines (cross axis) or items (main axis) is divided. */
enum AlignContent derives Eq, Show {
  case Start
  case End
  case FlexStart
  case FlexEnd
  case Center
  case Stretch
  case SpaceBetween
  case SpaceEvenly
  case SpaceAround
}
