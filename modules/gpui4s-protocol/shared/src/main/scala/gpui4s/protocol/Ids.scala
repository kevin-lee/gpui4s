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

/** The ID of an image. The Scala runtime makes it, and never uses it again for a different image. */
type ImageId = ImageId.Type
object ImageId extends Newtype[Long], CatsEqShow[Long]

/** The number of the last change of a text field that a message knows. It starts with 0, and the shim adds 1 for each
  * change of a person.
  */
type TextRevision = TextRevision.Type
object TextRevision extends Newtype[Long], CatsEqShow[Long]

/** The ID of a question to the shim. The Scala runtime makes it, and the answer has it too. */
type RequestId = RequestId.Type
object RequestId extends Newtype[Long], CatsEqShow[Long]

/** The place of a node in the list of children of its parent. The first child has 0. */
type ChildIndex = ChildIndex.Type
object ChildIndex extends InlinedNumericMin[Int], CatsEqShow[Int] {
  override inline def minValue: Int = 0
}

/** The place of a row in a virtual list. The first row has 0. */
type RowIndex = RowIndex.Type
object RowIndex extends InlinedNumericMin[Int], CatsEqShow[Int] {
  override inline def minValue: Int = 0
}

/** A number of rows of a virtual list. */
type RowCount = RowCount.Type
object RowCount extends InlinedNumericMin[Int], CatsEqShow[Int] {
  override inline def minValue: Int = 0
}
