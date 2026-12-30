package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.{AbsoluteLength, Key, VirtualRows}
import gpui4s.protocol.{Command, NodeId, RowCount, RowIndex}

import scala.annotation.tailrec

/** The rows that the backend has for each virtual list.
  *
  * They are not in [[Rendered]], because a request for rows changes only one list. So it needs no new nodes around the
  * list.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
final private[gpui4s] case class Lists(entries: Map[NodeId, Lists.Entry[?]])
private[gpui4s] object Lists {

  /** The rows from `first` on. `end` is the index after the last one. */
  final case class RowRange(first: Int, end: Int)
  object RowRange {
    val empty: RowRange = RowRange(0, 0)

    extension (range: RowRange) {
      def within(count: Int): RowRange  = RowRange(range.first.min(count), range.end.min(count))
      def contains(index: Int): Boolean = range.first <= index && index < range.end
      def indexes: List[Int]            = (range.first until range.end).toList
    }
  }

  final case class Row[+Msg](index: Int, key: ChildKey, rendered: Rendered[Msg])

  /** @param range the rows of the last request of the backend. It can go past the end of the list, which can grow later
    * @param kept  the rows that stay also outside of `range`, because a person used them. The backend knows them
    * @param rows  all rows that the backend has, in the order of their indexes
    */
  final case class Entry[+Msg](
    source: VirtualRows[Msg],
    rowHeight: AbsoluteLength,
    range: RowRange,
    kept: Set[NodeId],
    rows: List[Row[Msg]],
  )

  val empty: Lists = Lists(Map.empty)

  extension (lists: Lists) {
    def isEmpty: Boolean = lists.entries.isEmpty

    def get(id: NodeId): Option[Entry[Any]] = lists.entries.get(id)

    def updated(id: NodeId, entry: Entry[?]): Lists = Lists(lists.entries.updated(id, entry))

    def remove(id: NodeId): Lists = Lists(lists.entries - id)

    /** The rows of a list whose messages have the type `Msg`.
      *
      * The cast is correct when `Msg` is the type of the `Rendered.VirtualList` with this ID, because the diff makes the
      * node and the entry together, from one element.
      */
    @SuppressWarnings(Array("org.wartremover.warts.AsInstanceOf"))
    def rowsOf[Msg](id: NodeId): List[Rendered[Msg]] =
      lists.entries.get(id).toList.flatMap(_.rows.map(_.rendered.asInstanceOf[Rendered[Msg]])) // scalafix:ok
  }

  extension [Msg](entry: Entry[Msg]) {

    /** The rows that `source` needs in place of the rows of this entry: the ones of the range, and each kept one that is
      * still in the list. The search for a kept row starts at its old place, because most rows move a short way.
      */
    def indexesIn(source: VirtualRows[Any]): List[Int] = {
      val inRange = entry.range.within(source.count).indexes
      val kept    =
        entry.rows.collect { case Row(index, ChildKey.Unique(key), row) if entry.kept.contains(row.id) => (index, key) }
      kept match {
        case Nil => inRange
        case (start, _) :: _ =>
          val missing = kept.map { case (_, key) => key }.toSet -- inRange.map(source.keyAt)
          (inRange ::: search(source, start.min(source.count - 1), 0, missing, List.empty)).sorted
      }
    }

    /** The command that says which rows the children are. It is empty when the backend knows it already. */
    def placement(id: NodeId, before: Option[Entry[Any]]): List[Command] = {
      val isSame = before.exists { old =>
        old.source.count === entry.source.count && old.rowHeight === entry.rowHeight && hasSameRows(
          old.rows,
          entry.rows
        )
      }
      if (isSame)
        List.empty
      else
        List(
          Command.SetRows(
            id,
            RowCount.unsafeFrom(entry.source.count),
            entry.rowHeight,
            entry.rows.map(row => RowIndex.unsafeFrom(row.index)),
          )
        )
    }
  }

  @tailrec
  private def hasSameRows(a: List[Row[Any]], b: List[Row[Any]]): Boolean = (a, b) match {
    case (Nil, Nil) => true
    case (x :: xs, y :: ys) => x.index === y.index && x.rendered.id === y.rendered.id && hasSameRows(xs, ys)
    case (Nil, _ :: _) | (_ :: _, Nil) => false
  }

  /** Goes away from `start` in both directions until it found all keys, or until the end of the list. */
  @tailrec
  private def search(
    source: VirtualRows[Any],
    start: Int,
    distance: Int,
    missing: Set[Key],
    found: List[Int],
  ): List[Int] =
    if (missing.isEmpty || (start - distance < 0 && start + distance >= source.count)) {
      found
    } else {
      val places = List(start - distance, start + distance)
        .distinct
        .filter(index => index >= 0 && index < source.count && missing.contains(source.keyAt(index)))
      search(source, start, distance + 1, missing -- places.map(source.keyAt), places ::: found)
    }

}
