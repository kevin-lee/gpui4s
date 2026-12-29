package gpui4s.benchmark

import cats.syntax.all.*
import gpui4s.protocol.{CommandCodec, NodeId}
import gpui4s.runtime.RenderedTree

/** Measures `view`, the diff and the encoder, and prints a Markdown table. Section 5.5 of the design has the results.
  *
  * With memos, the diff calls the functions of the memos, so their work is in the time of the diff.
  *
  *   - `sbt benchmarkNative/run`: Scala Native in release mode
  *   - `sbt benchmarkJS/run`: Scala.js with the JavaScript output
  *   - `sbt "set ThisBuild / ProjectInfo.scalaJsUseWebAssembly := true; benchmarkJS/run"`: the WebAssembly output, which
  *     needs Node.js 25 or later
  *
  * Do not run another build at the same time.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object Benchmark {

  private val Sizes: List[Int] = List(1000, 10000)

  def main(args: Array[String]): Unit = {
    println("| Nodes | Memo | Case | Part | Median (us) | Min (us) | p95 (us) | Samples x repeats |")
    println("|---|---|---|---|---|---|---|---|")
    for {
      nodes   <- Sizes
      rowMemo <- RowMemo.values.toList
      change  <- Change.values.toList
    } rows(nodes, rowMemo, change)
    flatChildren()
    search()
  }

  private def rows(nodes: Int, rowMemo: RowMemo, change: Change): Unit = {
    val before   = Rows.ofNodes(nodes)
    val after    = Rows.change(before, change)
    val tree     = RenderedTree.create(Rows.view(before, rowMemo)).tree
    val element  = Rows.view(after, rowMemo)
    val commands = RenderedTree.update(tree, element).commands
    val print    = show(nodes, rowMemo.show, s"${change.show} (${commands.length.show} commands)")
    print("view", Measure.run(() => Rows.view(after, rowMemo)))
    print("diff", Measure.run(() => RenderedTree.update(tree, element)))
    print("encoder", Measure.run(() => CommandCodec.encode(commands)))
  }

  /** 10,000 children of one parent, each with a key. */
  private def flatChildren(): Unit = {
    val keys = (0 until 10000).toList
    val tree = RenderedTree.create(Rows.flat(keys)).tree
    List(
      "flat, nothing"  -> keys,
      "flat, 1 moved"  -> (keys.drop(1) ::: keys.take(1)),
      "flat, reversed" -> keys.reverse,
      // 7919 is a prime number, so each key comes one time.
      "flat, shuffled" -> keys.map(key => key * 7919 % 10000),
    ).foreach {
      case (name, order) =>
        val element  = Rows.flat(order)
        val commands = RenderedTree.update(tree, element).commands
        show(10000, "-", s"$name (${commands.length.show} commands)")(
          "diff",
          Measure.run(() => RenderedTree.update(tree, element)),
        )
    }
  }

  /** The search for the handler of a click. An unknown node is the worst case, because it visits each node. */
  private def search(): Unit = Sizes.foreach { nodes =>
    val tree = RenderedTree.create(Rows.view(Rows.ofNodes(nodes), RowMemo.With)).tree
    show(nodes, (RowMemo.With: RowMemo).show, "click")("search", Measure.run(() => tree.handlers(NodeId(-1L))))
  }

  private def show(nodes: Int, rowMemo: String, name: String)(part: String, timing: Timing): Unit = {
    def number(value: Double): String = f"$value%.1f"
    println(
      List(
        nodes.show,
        rowMemo,
        name,
        part,
        number(timing.median),
        number(timing.min),
        number(timing.p95),
        s"${timing.samples.show} x ${timing.repeats.show}",
      ).mkString("| ", " | ", " |")
    )
  }

}
