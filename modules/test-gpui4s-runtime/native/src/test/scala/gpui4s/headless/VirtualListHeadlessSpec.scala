package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.protocol.NodeId
import gpui4s.runtime.{BackendError, RuntimeError}
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}

/** The virtual list, from Scala to GPUI and back: the rows come from `view` while GPUI draws the frame.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object VirtualListHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("a list of 100000 rows shows each place, and Scala makes only the rows near the view", testCount),
    example("a field with the focus keeps its text and its keys far away from the view", testUsedField),
    example("unfinished Korean text stays when its row goes out of the view and back", testIme),
    example("a used row keeps its field when rows come before it, and loses it when its item goes", testItems),
    example("a list that becomes shorter shows its last rows", testShorter),
    property("random scrolls, texts and changes: the window shows the model, and the trees agree", testRandom)
      .config(_.copy(testLimit = 60)),
  )

  final private case class Model(items: Vector[Int], texts: Map[Int, String])

  private enum Msg {
    case Typed(item: Int, text: String)
    case Show(items: Vector[Int])
  }

  private val RowHeight = 20
  private val Height    = 100

  /** The list has the height of 5 rows. The button before it shows `next`. */
  final private class ListApp(items: Vector[Int]) extends AppEntry[Id, Model, Msg] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)
    val made: AtomicInteger                         = new AtomicInteger(0)
    val next: AtomicReference[Vector[Int]]          = new AtomicReference(items)
    val last: AtomicReference[Model]                = new AtomicReference(Model(items, Map.empty))

    private def row(model: Model)(item: Int): Element[Msg] = {
      val _ = made.incrementAndGet()
      div(
        text(s"row ${item.show}"),
        textField(model.texts.getOrElse(item, ""))
          .placeholder(s"field ${item.show}")
          .w(100.px)
          .onTextChanged(Msg.Typed(item, _)),
      ).flex.h(RowHeight.px)
    }

    override def window: WindowOptions = WindowOptions("list", 300.px, 200.px)

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def program: Program[Id, Model, Msg] = Program(
      init = (last.get, Cmd.none),
      update = (msg, model) => {
        val changed = msg match {
          case Msg.Typed(item, text) => model.copy(texts = model.texts.updated(item, text))
          case Msg.Show(_) => model.copy(items = next.get)
        }
        last.set(changed)
        (changed, Cmd.none)
      },
      view = model =>
        div(
          button("next").h(20.px).onClick(Msg.Show(Vector.empty)),
          virtualList(model.items, RowHeight.px)(identity)(row(model)).h(Height.px).w(300.px),
        ),
      subscriptions = _ => Sub.none,
    )
  }

  private def rowsOf(app: HeadlessApp): List[String] = app.drawnTexts.filter(_.startsWith("row "))

  private def list(app: HeadlessApp): Option[NodeId] = app.virtualLists.headOption

  private def scroll(app: HeadlessApp, y: Float): Either[BackendError, Unit] =
    list(app).toRight(BackendError.InvalidArgument).flatMap(app.scrollNode(_, y))

  private def show(app: HeadlessApp, entry: ListApp, items: Vector[Int]): Either[BackendError, Unit] = {
    entry.next.set(items)
    app.click("next")
  }

  private def labels(items: Int*): List[String] = items.toList.map(item => s"row ${item.show}")

  def testCount: Result = {
    val entry = new ListApp((0 until 100000).toVector)
    HeadlessApp.run(entry) { app =>
      val start    = (rowsOf(app), entry.made.get)
      val down     = scroll(app, -1000010f)
      val middle   = (rowsOf(app), entry.made.get)
      val top      = app.bounds("row 50000").map(_.y)
      val rows     = list(app).fold(0)(app.rowNodes(_).length)
      val toEnd    = scroll(app, -5000000f)
      val end      = rowsOf(app)
      val more     = scroll(app, 30f)
      val finished = (rowsOf(app), entry.made.get)
      Result.all(
        List(
          List(down, toEnd, more).sequence_ ==== Right(()),
          // 5 rows in the view, and 10 more on each side that has rows.
          start ==== ((labels(0, 1, 2, 3, 4), 15)),
          middle ==== ((labels(50000 to 50005*), 15 + 26)),
          top ==== Some(10f),
          rows ==== 26,
          end ==== labels(99995 to 99999*),
          // The rows 99985 to 99999 are enough for the small scroll too.
          finished ==== ((labels(99993 to 99998*), 15 + 26 + 15)),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

  private def shown(text: String, cursor: Int, marked: String): Option[HeadlessApp.Field] =
    HeadlessApp.Field(text, cursor, cursor, marked).some

  def testUsedField: Result = {
    val entry = new ListApp((0 until 100000).toVector)
    HeadlessApp.run(entry) { app =>
      val typed  = app.key("tab").flatMap(_ => app.key("tab")).flatMap(_ => app.typeText("ab"))
      val node   = app.fieldNode("field 1")
      val other  = app.fieldNode("field 2")
      val down   = scroll(app, -1000000f)
      val hidden = rowsOf(app)
      val away   = app.typeText("한")
      val focus  = app.focused
      val up     = scroll(app, 1000000f)
      Result.all(
        List(
          List(typed, down, away, up).sequence_ ==== Right(()),
          Result.assert(node.isDefined && other.isDefined),
          hidden.headOption ==== Some("row 50000"),
          focus ==== node,
          entry.last.get.texts ==== Map(1 -> "ab한"),
          app.fieldNode("field 1") ==== node,
          app.field("field 1") ==== shown("ab한", 3, "한"),
          Result.assert(app.fieldNode("field 2").exists(field => !other.contains(field))),
          rowsOf(app) ==== labels(0, 1, 2, 3, 4),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

  def testIme: Result = {
    val entry = new ListApp((0 until 1000).toVector)
    HeadlessApp.run(entry) { app =>
      val start  = app.key("tab").flatMap(_ => app.compose("하"))
      val down   = scroll(app, -10000f)
      val away   = app.compose("한")
      val up     = scroll(app, 10000f)
      val back   = app.field("field 0")
      val commit = app.commit("한")
      Result.all(
        List(
          List(start, down, away, up, commit).sequence_ ==== Right(()),
          back ==== shown("한", 1, "한"),
          app.field("field 0") ==== shown("한", 1, ""),
          entry.last.get.texts ==== Map(0 -> "한"),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testItems: Result = {
    val items = (0 until 1000).toVector
    val entry = new ListApp(items)
    HeadlessApp.run(entry) { app =>
      val typed   = app.key("tab").flatMap(_ => app.typeText("abc")).flatMap(_ => app.key("left"))
      val node    = app.fieldNode("field 0")
      // The row 0 goes to the place 503, so it is not in the view.
      val moved   = show(app, entry, (-3 to -1).toVector ++ items.slice(1, 501) ++ Vector(0) ++ items.drop(501))
      val rows    = rowsOf(app)
      val far     = (app.fieldNode("field 0"), app.field("field 0"))
      val back    = show(app, entry, items)
      val again   = (app.fieldNode("field 0"), app.field("field 0"))
      val removed = show(app, entry, items.drop(1))
      val gone    = app.fieldNode("field 0")
      val added   = show(app, entry, items)
      Result.all(
        List(
          List(typed, moved, back, removed, added).sequence_ ==== Right(()),
          Result.assert(node.isDefined),
          rows ==== labels(-3, -2, -1, 1, 2),
          far ==== ((node, shown("abc", 2, ""))),
          again ==== ((node, shown("abc", 2, ""))),
          gone ==== None,
          // The new field has the text of the model and nothing else of the old one.
          Result.assert(app.fieldNode("field 0").exists(field => !node.contains(field))),
          app.field("field 0") ==== shown("abc", 3, ""),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

  def testShorter: Result = {
    val items = (0 until 1000).toVector
    val entry = new ListApp(items)
    HeadlessApp.run(entry) { app =>
      val down  = scroll(app, -10000f)
      val few   = show(app, entry, items.take(8))
      val short = rowsOf(app)
      val none  = show(app, entry, Vector.empty)
      val empty = rowsOf(app)
      val all   = show(app, entry, items)
      Result.all(
        List(
          List(down, few, none, all).sequence_ ==== Right(()),
          short ==== labels(3 to 7*),
          empty ==== List.empty,
          rowsOf(app) ==== labels(0 to 4*),
          entry.errors.get ==== List.empty,
          app.treesAgree ==== true,
        )
      )
    }
  }

  private enum Act {
    case Scroll(rows: Int)
    case Tab
    case Type(text: String)
    case Compose(text: String)
    case Show(items: Vector[Int])
  }

  private def genItems: Gen[Vector[Int]] =
    Gen.list(Gen.int(Range.constant(0, 60)), Range.linear(0, 50)).map(_.distinct.toVector)

  private def genAct: Gen[Act] = {
    val text = Gen.string(Gen.element1('a', '한'), Range.linear(1, 3))
    Gen.choice1(
      Gen.int(Range.linearFrom(0, -40, 40)).map(Act.Scroll(_)),
      Gen.constant(Act.Tab),
      text.map(Act.Type(_)),
      text.map(Act.Compose(_)),
      genItems.map(Act.Show(_)),
    )
  }

  def testRandom: Property =
    for {
      items <- genItems.log("items")
      acts  <- Gen.list(genAct, Range.linear(0, 25)).log("acts")
    } yield {
      val entry = new ListApp(items)
      HeadlessApp.run(entry) { app =>
        val results = acts.zipWithIndex.map {
          case (act, at) =>
            act match {
              case Act.Scroll(rows) => val _ = scroll(app, (rows * RowHeight).toFloat)
              case Act.Tab => val _ = app.key("tab")
              case Act.Type(text) => val _ = app.typeText(text)
              // It gives an error when no field has the focus.
              case Act.Compose(text) => val _ = app.compose(text)
              case Act.Show(next) => val _ = show(app, entry, next)
            }
            val model = entry.last.get
            val rows  = rowsOf(app)
            val first = rows.headOption.fold(0)(row => model.items.indexWhere(item => row === s"row ${item.show}"))
            Result
              .all(
                List(
                  // The view shows 5 rows with no gap, or 6 when it starts inside a row.
                  rows ==== labels(model.items.slice(first, first + rows.length)*),
                  Result.assert(rows.lengthIs >= model.items.length.min(Height / RowHeight)),
                  // Each row that the tree has, also outside of the view.
                  model
                    .items
                    .flatMap(item => app.field(s"field ${item.show}").map(field => (item, field.text)))
                    .filter { case (item, text) => text =!= model.texts.getOrElse(item, "") } ==== Vector.empty,
                  entry.errors.get ==== List.empty,
                  app.treesAgree ==== true,
                )
              )
              .log(s"after ${(at + 1).show} acts")
        }
        Result.all(results)
      }
    }

}
