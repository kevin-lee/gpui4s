package gpui4s.protocol

import refined4s.*
import refined4s.modules.cats.derivation.*
import refined4s.types.all.*

/** The ID of a node of the retained tree. The Scala runtime makes it.
  * All 64 bits go to Rust, which reads them as a number with no sign.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
type NodeId = NodeId.Type
object NodeId extends Newtype[Long], CatsEqShow[Long]

/** The ID of a window. The Scala runtime makes it. */
type WindowId = WindowId.Type
object WindowId extends Newtype[Long], CatsEqShow[Long]

/** The place of a node in the list of children of its parent. The first child has 0. */
type ChildIndex = ChildIndex.Type
object ChildIndex extends InlinedNumericMin[Int], CatsEqShow[Int] {
  override inline def minValue: Int = 0
}

/** The number of clicks that follow each other. A double click has 2. */
type ClickCount = ClickCount.Type
object ClickCount extends InlinedNumericMin[Int], CatsEqShow[Int] {
  override inline def minValue: Int = 0
}
