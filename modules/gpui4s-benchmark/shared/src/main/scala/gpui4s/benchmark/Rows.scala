package gpui4s.benchmark

import cats.{Eq, Show}
import cats.derived.*
import cats.syntax.all.*
import gpui4s.ui.*

/** The data of 1 row. A row shows it with 5 nodes. */
final case class Row(id: Long, title: String, count: Int) derives Eq

/** If each row is in a memo. */
enum RowMemo derives Eq, Show {
  case With
  case Without
}

/** What is different between 2 renders. */
enum Change derives Eq, Show {
  case Nothing
  case OneText
  case OneMoved
  case All
}

/** The app that the benchmark measures: a list of rows with keys.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object Rows {

  /** `div`, 2 texts, and a button with its text. */
  val NodesOfRow: Int = 5

  /** The rows of a tree with about `nodes` nodes. */
  def ofNodes(nodes: Int): List[Row] =
    (1 to nodes / NodesOfRow).toList.map(n => Row(n.toLong, s"Row ${n.show}", n))

  /** Each row is a new object, as after an update that builds the list again. */
  def change(rows: List[Row], change: Change): List[Row] = change match {
    case Change.Nothing => rows.map(_.copy())
    case Change.OneText =>
      val middle = rows.length / 2
      rows.zipWithIndex.map { case (row, at) => if (at === middle) row.copy(count = row.count + 1) else row.copy() }
    case Change.OneMoved => rows.drop(1).map(_.copy()) ::: rows.take(1).map(_.copy())
    case Change.All => rows.map(row => row.copy(title = s"${row.title}!", count = row.count + 1))
  }

  private def rowView(row: Row): Element[Long] =
    div
      .flex
      .gap(8.px)
      .p(4.px)
      .bg(Color.rgb(0x2e7d32))(
        text(row.title),
        text(row.count.show),
        button("+").px(8.px).onClick(row.id),
      )

  def view(rows: List[Row], rowMemo: RowMemo): Element[Long] =
    div
      .flex
      .flexCol(
        rows.map { row =>
          val element = rowMemo match {
            case RowMemo.With => memo(row)(rowView)
            case RowMemo.Without => rowView(row)
          }
          element.key(row.id)
        }*
      )

  /** The same rows in a virtual list. */
  def virtual(rows: Vector[Row]): Element[Long] = virtualList(rows, 32.px)(_.id)(row => memo(row)(rowView))

  /** One parent with many children, for the cost of the moves. */
  def flat(keys: List[Int]): Element[Long] = div(keys.map(key => text("a").key(key))*)

}
