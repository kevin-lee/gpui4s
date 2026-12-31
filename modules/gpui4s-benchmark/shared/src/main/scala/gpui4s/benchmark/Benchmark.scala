package gpui4s.benchmark

import cats.syntax.all.*
import gpui4s.core.WindowOptions
import gpui4s.protocol.{CommandCodec, NodeId, WindowId}
import gpui4s.runtime.{Lists, RenderedTree}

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
    longList()
    moreWindows()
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

  /** A long list with all its rows, and as a virtual list with the rows that a window needs. It measures the part of Scala
    * only. GPUI also draws all rows of the first one in each frame.
    */
  private def longList(): Unit = List(1000, 100000).foreach { count =>
    val rows   = Rows.ofNodes(count * Rows.NodesOfRow)
    val items  = rows.toVector
    val middle = count / 2
    val near   = Lists.RowRange(middle - 20, middle + 20)
    val next   = Lists.RowRange(middle - 10, middle + 30)

    val changed      = Rows.change(rows, Change.OneText)
    val changedItems = changed.toVector
    val tree         = RenderedTree.create(Rows.view(rows, RowMemo.With)).tree
    val virtual      = withRows(items, near)

    def print(kind: String, name: String)(timing: Timing): Unit =
      show(count * Rows.NodesOfRow, kind, s"${count.show} rows, $name")("Scala", timing)

    print("all rows", "first view")(
      Measure.runSlow(() => CommandCodec.encode(RenderedTree.create(Rows.view(rows, RowMemo.With)).commands))
    )
    print("virtual", "first view")(Measure.run { () =>
      val created = RenderedTree.create(Rows.virtual(items))
      CommandCodec.encode(created.commands ::: rowsOf(created.tree, near).toList.flatMap(_.commands))
    })
    print("all rows", "1 text")(
      Measure.runSlow(() => CommandCodec.encode(RenderedTree.update(tree, Rows.view(changed, RowMemo.With)).commands))
    )
    print("virtual", "1 text")(
      Measure.run(() => CommandCodec.encode(RenderedTree.update(virtual, Rows.virtual(changedItems)).commands))
    )
    // A list with all rows needs no work of Scala for a scroll.
    print("virtual", "scroll by 10 rows")(
      Measure.run(() => CommandCodec.encode(rowsOf(virtual, next).toList.flatMap(_.commands)))
    )
  }

  /** `view`, the diff and the encoder for an app with 10,000 nodes in its main window, when 1 text changes there. All
    * windows run for each change of the model, also the ones that do not change.
    */
  private def moreWindows(): Unit = {
    val rows    = Rows.ofNodes(10000)
    val changed = Rows.change(rows, Change.OneText)
    for {
      rowMemo <- RowMemo.values.toList
      extra   <- List(none[Int], 1000.some, 10000.some)
    } {
      val others                                     = extra.map(Rows.ofNodes).toList
      def views: List[RenderedTree.WindowView[Long]] = others.map { rows =>
        RenderedTree.WindowView(WindowId(2L), WindowOptions.titled("extra"), Rows.view(rows, rowMemo))
      }
      val tree = RenderedTree.showWindows(RenderedTree.create(Rows.view(rows, rowMemo)).tree, views).tree
      show(10000, rowMemo.show, extra.fold("1 window")(nodes => s"2 windows, the second has ${nodes.show} nodes"))(
        "Scala",
        Measure.run { () =>
          val main  = RenderedTree.update(tree, Rows.view(changed, rowMemo))
          val shown = if (others.isEmpty) List.empty else RenderedTree.showWindows(main.tree, views).commands
          CommandCodec.encode(main.commands ::: shown)
        },
      )
    }
  }

  private def rowsOf(tree: RenderedTree[Long], range: Lists.RowRange): Option[RenderedTree.Rendering[Long]] =
    tree.lists.entries.keys.headOption.flatMap(RenderedTree.showRows(tree, _, range, Set.empty))

  /** The tree after the shim asked for these rows. */
  private[benchmark] def withRows(items: Vector[Row], range: Lists.RowRange): RenderedTree[Long] = {
    val tree = RenderedTree.create(Rows.virtual(items)).tree
    rowsOf(tree, range).fold(tree)(_.tree)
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
