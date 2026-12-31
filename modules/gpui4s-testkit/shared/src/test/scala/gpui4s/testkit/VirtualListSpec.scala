package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}

/** Virtual lists with the reference backend: which rows Scala makes, and which rows keep their nodes.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object VirtualListSpec extends Properties {

  override def tests: List[Test] = List(
    example("a list of 100000 rows makes only the rows that the backend needs", testCount),
    example("a request makes only the rows that are new", testNewRows),
    example("a pass makes only the rows of the last request again, and an equal memo none", testPass),
    example("a used row stays, and each other row that leaves loses its nodes", testUsed),
    example("a used row keeps its node when it moves in the list, also far away", testUsedMoves),
    example("a used row goes with its item", testUsedRemoved),
    example("a row in the view keeps its node when rows come before it", testInsertBefore),
    example("the backend knows the new length of a list whose rows in the view stay the same", testLonger),
    example("a shorter list has no row after its end", testShorter),
    example("the handlers of the rows work, also in a list in a row and through map", testHandlers),
    example("Cmd.focus finds an element of a row that the backend has", testFocus),
    example("a text field in a row shows the text of the model again", testField),
    example("an image goes with the last row that shows it", testImage),
    example("2 rows with the same key are reported once", testDuplicateKeys),
    example("a row function that throws is reported, and the app continues", testThrows),
    example("a request for an unknown list or after the end of the app changes nothing", testUnknown),
    property("random scrolls and changes: the backend has the correct rows, and used rows keep their nodes", testRandom)
      .config(_.copy(testLimit = 300)),
  )

  final private case class App[Msg](
    backend: ReferenceBackend,
    errors: AtomicReference[List[RuntimeError]],
    made: AtomicInteger,
  ) {
    def list: NodeId = backend.lists.headOption.getOrElse(NodeId(0L))

    def indexes: List[Int] = backend.rows(list).map { case (index, _) => index }

    /** The node of the row with this index. */
    def node(index: Int): Option[NodeId] = backend.rows(list).collectFirst { case (`index`, id) => id }

    /** The number of rows that `act` made. */
    def madeBy(act: => Unit): Int = {
      val before = made.get
      act
      made.get - before
    }

    def click(node: NodeId): Unit =
      backend.send(List(Event.Click(node, ClickSource.Mouse, Position(0.px, 0.px), Set.empty, ClickCount(1))))

    /** The texts below a node. */
    def texts(node: NodeId): List[String] =
      TreeShape.ofReference(backend.tree, node).toList.flatMap(_.nodes).map(_.content).collect {
        case TreeShape.Content.Text(content) => content
      }
  }

  /** The messages change the model. */
  private def open[Model](first: Model)(
    view: (AtomicInteger, Model) => Element[Model => Model]
  ): App[Model => Model] = openWith(first, Cmd.none)(view)

  private def openWith[Model](first: Model, cmd: Cmd[Id, Model => Model])(
    view: (AtomicInteger, Model) => Element[Model => Model]
  ): App[Model => Model] = {
    val backend = ReferenceBackend.create()
    val errors  = new AtomicReference(List.empty[RuntimeError])
    val made    = new AtomicInteger(0)
    val _       = Runtime.start(
      Program[Id, Model, Model => Model](
        (first, Cmd.none),
        (change, model) => (change(model), cmd),
        view(made, _),
        _ => Sub.none,
      ),
      WindowOptions("test", 300.px, 200.px),
      CloseQuestion.default,
      _ => List.empty,
      _ => List.empty,
      _ => List.empty,
      backend,
    ) { error =>
      val _ = errors.updateAndGet(error :: _)
    }
    backend.send(List(Event.WindowOpened(WindowId(1L))))
    App(backend, errors, made)
  }

  private type Change = Vector[Int] => Vector[Int]

  /** A button with a text field after it. The click runs `change`. */
  private def row(made: AtomicInteger, change: Change)(n: Int): Element[Change] = {
    val _ = made.incrementAndGet()
    button(s"row ${n.show}").onClick(change)(textField("").onTextChanged(_ => identity[Vector[Int]]))
  }

  /** The item `n` is the row `n` at the start. A click on a row runs `change`. */
  private def openRows(count: Int)(change: Change): App[Change] =
    open((0 until count).toVector) { (made, items) =>
      div(virtualList(items, 20.px)(identity)(row(made, change)))
    }

  def testCount: Result = {
    val app    = openRows(100000)(identity)
    val start  = app.made.get
    val first  = app.madeBy(app.backend.needRows(app.list, 0, 15, List.empty))
    val middle = app.madeBy(app.backend.needRows(app.list, 50000, 25, List.empty))
    val rows   = app.indexes
    val nodes  = app.backend.tree.nodes.size
    Result.all(
      List(
        (start, first, middle) ==== ((0, 15, 25)),
        rows ==== (50000 until 50025).toList,
        // The root, the list, and 3 nodes for each row.
        nodes ==== 2 + 25 * 3,
        app.node(50000).map(app.texts) ==== Some(List("row 50000")),
        app.errors.get ==== List.empty,
      )
    )
  }

  def testNewRows: Result = {
    val app    = openRows(1000)(identity)
    app.backend.needRows(app.list, 0, 20, List.empty)
    val before = app.node(12)
    val made   = app.madeBy(app.backend.needRows(app.list, 10, 20, List.empty))
    val same   = app.madeBy(app.backend.needRows(app.list, 10, 20, List.empty))
    val clip   = app.madeBy(app.backend.needRows(app.list, 995, Int.MaxValue, List.empty))
    Result.all(
      List(
        (made, same, clip) ==== ((10, 0, 5)),
        Result.assert(before.isDefined),
        app.indexes ==== (995 until 1000).toList,
      )
    )
  }

  def testPass: Result = {
    val calls = new AtomicInteger(0)
    val app   = open(0) { (made, n) =>
      div(
        button("add").onClick((_: Int) + 1),
        text(n.show),
        virtualList((0 until 1000).toVector, 20.px)(identity) { item =>
          val _ = made.incrementAndGet()
          memo(item) { item =>
            val _ = calls.incrementAndGet()
            text(item.show)
          }
        },
      )
    }
    app.backend.needRows(app.list, 100, 20, List.empty)
    val nodes = app.backend.rows(app.list)
    val made  = app.madeBy(app.click(NodeId(2L)))
    Result.all(List(made ==== 20, calls.get ==== 20, app.backend.rows(app.list) ==== nodes))
  }

  private def openUsed(change: Change): (App[Change], Option[NodeId]) = {
    val app  = openRows(100000)(change)
    app.backend.needRows(app.list, 0, 20, List.empty)
    val used = app.node(5)
    app.backend.needRows(app.list, 0, 20, used.toList)
    (app, used)
  }

  def testUsed: Result = {
    val (app, used) = openUsed(identity)
    val other       = app.node(6)
    app.backend.needRows(app.list, 500, 3, used.toList)
    val away        = app.indexes
    app.backend.needRows(app.list, 0, 20, used.toList)
    val back        = (app.node(5), app.node(6))
    app.backend.needRows(app.list, 500, 3, List.empty)
    Result.all(
      List(
        away ==== List(5, 500, 501, 502),
        back match {
          case (same, made) => Result.all(List(same ==== used, Result.assert(made.isDefined && made =!= other)))
        },
        // A row that nobody uses any more goes as the other ones.
        app.indexes ==== List(500, 501, 502),
        app.backend.unusedNodes ==== Set.empty[NodeId],
      )
    )
  }

  /** A click on the row 0 changes the list. */
  private def afterClick(app: App[Change]): Unit = app.node(0).foreach(app.click)

  def testUsedMoves: Result = Result.all(
    List[(Change, Int)](
      // To the end, to the start, and 1 place down.
      ((items: Vector[Int]) => items.filterNot(_ === 5) :+ 5) -> 99999,
      ((items: Vector[Int]) => 5 +: items.filterNot(_ === 5)) -> 0,
      ((items: Vector[Int]) => -1 +: items)                   -> 6,
      ((items: Vector[Int]) => items.reverse)                 -> 99994,
    ).map {
      case (change, place) =>
        val (app, used) = openUsed(change)
        afterClick(app)
        Result.all(
          List(
            app.node(place) ==== used,
            app.indexes ==== ((0 until 20).toList ::: List(place)).distinct,
            used.map(app.texts) ==== Some(List("row 5")),
            app.errors.get ==== List.empty,
          )
        )
    }
  )

  def testUsedRemoved: Result = {
    val (app, used) = openUsed(_.filterNot(_ === 5))
    afterClick(app)
    val nodes       = app.backend.tree.nodes
    app.backend.needRows(app.list, 500, 3, used.toList)
    Result.all(
      List(
        Result.assert(used.forall(!nodes.contains(_))),
        app.indexes ==== List(500, 501, 502),
      )
    )
  }

  def testInsertBefore: Result = {
    val app    = openRows(100)(-1 +: _)
    app.backend.needRows(app.list, 0, 10, List.empty)
    val before = (0 until 9).toList.map(app.node)
    afterClick(app)
    Result.all(
      List(
        (1 until 10).toList.map(app.node) ==== before,
        app.node(0).map(app.texts) ==== Some(List("row -1")),
        app.indexes ==== (0 until 10).toList,
      )
    )
  }

  def testLonger: Result = {
    val app    = openRows(100)(_ ++ (100 until 200))
    app.backend.needRows(app.list, 0, 10, List.empty)
    val before = app.backend.rows(app.list)
    afterClick(app)
    val count  = app.backend.tree.nodes.get(app.list).collect {
      case ReferenceNode.VirtualList(_, _, _, _, rows) => rows.count.value
    }
    Result.all(List(count ==== Some(200), app.backend.rows(app.list) ==== before))
  }

  def testShorter: Result = {
    val app = openRows(100)(_ => Vector(7))
    app.backend.needRows(app.list, 90, 10, List.empty)
    app.node(95).foreach(app.click)
    val now = app.indexes
    app.backend.needRows(app.list, 0, 1, List.empty)
    Result.all(
      List(
        now ==== List.empty,
        app.indexes ==== List(0),
        app.node(0).map(app.texts) ==== Some(List("row 7")),
      )
    )
  }

  def testHandlers: Result = {
    val app    = open(List.empty[String]) { (_, log) =>
      def item(name: String): Element[String] = button(name).onClick(name)
      div(
        text(log.mkString(",")),
        virtualList(Vector("a", "b"), 20.px)(_.length + 0L) { outer =>
          virtualList(Vector(1, 2), 10.px)(identity)(inner => item(s"$outer${inner.show}")).map(_ + "!")
        }.map(name => (_: List[String]) ::: List(name)),
      )
    }
    app.backend.needRows(app.list, 0, 2, List.empty)
    val inner  = app.backend.lists.drop(1)
    inner.foreach(app.backend.needRows(_, 0, 2, List.empty))
    val leaves = inner.flatMap(app.backend.rows).map { case (_, node) => node }
    leaves.foreach(app.click)
    val shown  = app.texts(NodeId(1L)).headOption
    // The lists in the rows go with their rows.
    app.backend.needRows(app.list, 0, 0, List.empty)
    Result.all(
      List(
        shown ==== Some("a1!,a2!,b1!,b2!"),
        app.backend.lists ==== List(app.list),
        app.backend.tree.nodes.size ==== 3,
      )
    )
  }

  def testFocus: Result = {
    val app     = openWith(0, Cmd.focus(FocusHandle.of(3))) { (_, _) =>
      div(
        button("focus").onClick(identity[Int]),
        virtualList((0 until 100).toVector, 20.px)(identity)(n => button(n.show).trackFocus(FocusHandle.of(n))),
      )
    }
    app.click(NodeId(2L))
    val missing = app.errors.get
    app.backend.needRows(app.list, 0, 10, List.empty)
    app.click(NodeId(2L))
    Result.all(
      List(
        missing ==== List(RuntimeError.FocusTargetNotFound(FocusHandle.of(3))),
        app.backend.focused.map(_.some) ==== List(app.node(3)),
      )
    )
  }

  def testField: Result = {
    val app    = open(Map(1 -> "one")) { (_, names) =>
      memo(names) { names =>
        div(
          virtualList(Vector(0, 1, 2), 20.px)(identity) { n =>
            textField(names.getOrElse(n, "")).onTextChanged(text => (_: Map[Int, String]).updated(n, text.take(3)))
          }
        )
      }
    }
    app.backend.needRows(app.list, 0, 3, List.empty)
    val fields = List(0, 1, 2).flatMap(app.node(_).toList)
    fields.slice(1, 2).foreach(app.backend.typeText(_, "long"))
    // The text of the model does not change here, so the memo hides the field.
    fields.slice(1, 2).foreach(app.backend.typeText(_, "lonely"))
    Result.all(
      List(
        fields.map(app.backend.fieldText) ==== List(Some(""), Some("lon"), Some("")),
        app.errors.get ==== List.empty,
      )
    )
  }

  def testImage: Result = {
    val icon  = ImageBytes.ofText("<svg/>")
    val app   = open(0)((_, _) => div(virtualList((0 until 100).toVector, 20.px)(identity)(_ => svg(icon).size(9.px))))
    app.backend.needRows(app.list, 0, 10, List.empty)
    val first = app.backend.tree.images.keySet
    app.backend.needRows(app.list, 50, 10, List.empty)
    val moved = app.backend.tree.images.keySet
    app.backend.needRows(app.list, 0, 0, List.empty)
    Result.all(List(first.size ==== 1, moved ==== first, app.backend.tree.images.size ==== 0))
  }

  def testDuplicateKeys: Result = {
    val app  = open(0)((_, _) => div(virtualList(Vector(1, 2, 1, 3), 20.px)(identity)(n => text(n.show))))
    app.backend.needRows(app.list, 0, 2, List.empty)
    val none = app.errors.get
    app.backend.needRows(app.list, 0, 3, List.empty)
    app.backend.needRows(app.list, 0, 4, List.empty)
    Result.all(
      List(
        none ==== List.empty,
        app.errors.get ==== List(RuntimeError.DuplicateKey(app.list, Key.Number(1L))),
        app.indexes ==== List(0, 1, 2, 3),
      )
    )
  }

  def testThrows: Result = {
    val app    = open(0) { (_, _) =>
      div(virtualList((0 until 100).toVector, 20.px)(identity)(n => if (n === 50) sys.error("row") else text(n.show)))
    }
    app.backend.needRows(app.list, 0, 10, List.empty)
    val before = app.backend.tree
    app.backend.needRows(app.list, 45, 10, List.empty)
    val after  = app.backend.tree
    app.backend.needRows(app.list, 60, 2, List.empty)
    Result.all(
      List(
        after ==== before,
        app.errors.get.map {
          case RuntimeError.AppFailed(function, _) => function.some
          case _ => none
        } ==== List(Some(AppFunction.View)),
        app.indexes ==== List(60, 61),
      )
    )
  }

  def testUnknown: Result = {
    val app     = openRows(10)(identity)
    app.backend.needRows(NodeId(99L), 0, 5, List.empty)
    val unknown = app.errors.get
    app.backend.send(List(Event.RowsNeeded(app.list, RowIndex(0), RowCount(5), List.empty)))
    val event   = app.errors.get.length
    app.backend.send(List(Event.WindowClosed(WindowId(1L))))
    app.backend.needRows(app.list, 0, 5, List.empty)
    Result.all(
      List(
        unknown ==== List(RuntimeError.HandlerNotFound(NodeId(99L))),
        event ==== 2,
        app.indexes ==== List.empty,
      )
    )
  }

  /** What a person or the app does. */
  private enum Act {
    case Scroll(first: Int, count: Int)

    /** A person uses the row at this place of the view. */
    case Use(at: Int)
    case Change(items: Vector[Int])
  }

  private def describe(act: Act): String = act match {
    case Act.Scroll(first, count) => s"scroll to ${first.show} with ${count.show} rows"
    case Act.Use(at) => s"use the row at ${at.show}"
    case Act.Change(items) => s"change to ${items.mkString_(", ")}"
  }

  private def genItems: Gen[Vector[Int]] =
    Gen.list(Gen.int(Range.constant(0, 40)), Range.linear(0, 30)).map(_.distinct.toVector)

  private def genAct: Gen[Act] = Gen.choice1(
    for {
      first <- Gen.int(Range.constant(0, 30))
      count <- Gen.int(Range.constant(0, 10))
    } yield Act.Scroll(first, count),
    Gen.int(Range.constant(0, 9)).map(Act.Use(_)),
    genItems.map(Act.Change(_)),
  )

  /** `used` has the item of each row that a person used, with its node. */
  final private case class Expected(items: Vector[Int], first: Int, count: Int, used: Map[Int, NodeId]) {
    def range: List[Int] = (first.min(items.length) until (first + count).min(items.length)).toList

    def indexes: List[Int] = (range ::: used.keys.toList.map(items.indexOf(_))).distinct.sorted
  }

  def testRandom: Property =
    for {
      start <- genItems.log("start")
      acts  <- Gen.list(genAct, Range.linear(0, 30)).log("acts")
    } yield {
      val next         = new AtomicReference(start)
      val app          = open(start) { (_, items) =>
        div(
          button("change").onClick((_: Vector[Int]) => next.get),
          virtualList(items, 20.px)(identity)(n => text(n.show)),
        )
      }
      val (_, results) = acts.mapAccumulate(Expected(start, 0, 0, Map.empty)) { (before, act) =>
        def ask(expected: Expected): Expected = {
          app.backend.needRows(app.list, expected.first, expected.count, expected.used.values.toList)
          expected
        }
        val after                             = act match {
          case Act.Scroll(first, count) => ask(before.copy(first = first, count = count))
          case Act.Use(at) =>
            val item = before.range.lift(at).flatMap(before.items.lift(_))
            val node = before.range.lift(at).flatMap(app.node)
            ask(before.copy(used = before.used ++ item.zip(node).toList))
          case Act.Change(items) =>
            next.set(items)
            app.click(NodeId(2L))
            before.copy(items = items, used = before.used.filter { case (item, _) => items.contains(item) })
        }
        val rows                              = app.backend.rows(app.list)
        val shown                             = rows.map { case (index, node) => (index, app.texts(node)) }
        val nodes                             = rows.map { case (_, node) => node }.toSet
        (
          after,
          Result
            .all(
              List(
                shown ==== after.indexes.map(index => (index, after.items.lift(index).map(_.show).toList)),
                Result.assert(after.used.values.forall(nodes.contains)),
                app.backend.tree.nodes.size ==== 4 + rows.length,
                app.errors.get ==== List.empty,
              )
            )
            .log(describe(act)),
        )
      }
      Result.all(results)
    }

}
