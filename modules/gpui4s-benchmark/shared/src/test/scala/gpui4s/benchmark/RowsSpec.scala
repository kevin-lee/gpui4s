package gpui4s.benchmark

import gpui4s.protocol.Command
import gpui4s.runtime.{Lists, RenderedTree}
import hedgehog.*
import hedgehog.runner.*

/** Checks that the benchmark measures what its names say.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object RowsSpec extends Properties {

  override def tests: List[Test] = List(
    example("a tree has the number of nodes in its name, and the root", testNodes),
    example("each change sends its commands, with and without memo", testChanges),
    example("a virtual list has the nodes of its 40 rows only, and a changed text sends 1 command", testVirtual),
  )

  private def created(commands: List[Command]): Int = commands.collect { case Command.CreateNode(_, _) => 1 }.sum

  def testNodes: Result = Result.all(
    for {
      nodes   <- List(1000, 10000)
      rowMemo <- RowMemo.values.toList
    } yield created(RenderedTree.create(Rows.view(Rows.ofNodes(nodes), rowMemo)).commands) ==== nodes + 1
  )

  def testVirtual: Result = {
    val rows    = Rows.ofNodes(1000 * Rows.NodesOfRow)
    val tree    = Benchmark.withRows(rows.toVector, Lists.RowRange(480, 520))
    val changed = Rows.virtual(Rows.change(rows, Change.OneText).toVector)
    Result.all(
      List(
        tree.lists.entries.values.map(_.rows.length).toList ==== List(40),
        RenderedTree.update(tree, changed).commands.length ==== 1,
      )
    )
  }

  def testChanges: Result = {
    val before = Rows.ofNodes(1000)
    Result.all(
      for {
        rowMemo            <- RowMemo.values.toList
        (change, expected) <-
          List((Change.Nothing, 0), (Change.OneText, 1), (Change.OneMoved, 1), (Change.All, before.length * 2))
      } yield RenderedTree
        .update(
          RenderedTree.create(Rows.view(before, rowMemo)).tree,
          Rows.view(Rows.change(before, change), rowMemo),
        )
        .commands
        .length ==== expected
    )
  }

}
