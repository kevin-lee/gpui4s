package gpui4s.core

/** The rows of a [[virtualList]]. The runtime calls the functions only for the rows near the view.
  *
  * @param count     the number of rows of the whole list
  * @param keyAt     the key of the row at an index from 0 to `count - 1`
  * @param elementAt the element of the row at an index
  * @author Kevin Lee
  * @since 2026-12-30
  */
final case class VirtualRows[+Msg](count: Int, keyAt: Int => Key, elementAt: Int => Element[Msg])
object VirtualRows {

  extension [A](rows: VirtualRows[A]) {
    def map[B](f: A => B): VirtualRows[B] =
      VirtualRows(rows.count, rows.keyAt, index => Element.Mapped(rows.elementAt(index), f))
  }
}
