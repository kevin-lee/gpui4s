package gpui4s.core

import cats.Functor
import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object ElementSpec extends Properties {

  override def tests: List[Test] = List(
    property("Functor[Element]: map(identity) changes nothing", testIdentity),
    property("Functor[Element]: 2 maps are equal to 1 map of the composed function", testComposition),
    property("the extension method map is equal to the one of Functor", testMapMethod),
    example("onClick replaces the handler, and children are added at the end", testBuilder),
    property("onClickWith gives the event to the handler", testOnClickWith),
    example("button is a div with a text and no style", testButton),
    example("key puts a number or a text around the element", testKey),
    example("memo keeps the dependency and does not call render", testMemo),
    example("2 calls of memo have 2 places, and 1 call has 1 place", testMemoSite),
    example("a generic function with memo needs a MemoSite", testGenericMemo),
  )

  /** What the runtime can see of an element. Functions cannot be compared, so this has their results for some events. */
  enum Observed {
    case Div(style: Style, clicks: Option[List[Option[Int]]], children: List[Observed])
    case Text(content: String)
  }

  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  private def observe(element: Element[Int], events: List[ClickEvent]): Observed = {
    def go[A](element: Element[A], toMsg: A => Int): Observed = element match {
      case Element.Div(style, handler, children) =>
        Observed.Div(style, handler.map(f => events.map(f(_).map(toMsg))), children.map(go(_, toMsg)))
      case Element.Text(content) => Observed.Text(content)
      case Element.Mapped(inner, f) => go(inner, f.andThen(toMsg))
      case Element.Keyed(_, inner) => go(inner, toMsg)
      case Element.Memo(_, dependency, _, render) => go(render(dependency), toMsg)
    }
    go(element, identity)
  }

  private def genEvents: Gen[List[ClickEvent]] = Gen.list(CoreGens.genClickEvent, Range.linear(1, 5))

  def testIdentity: Property =
    for {
      element <- CoreGens.genElement(3).log("element")
      events  <- genEvents.log("events")
    } yield observe(Functor[Element].map(element)(identity), events) ==== observe(element, events)

  def testComposition: Property =
    for {
      element <- CoreGens.genElement(3).log("element")
      events  <- genEvents.log("events")
      a       <- Gen.int(Range.linear(-10, 10)).log("a")
      b       <- Gen.int(Range.linear(-10, 10)).log("b")
    } yield {
      val f = (n: Int) => n + a
      val g = (n: Int) => n * b
      observe(Functor[Element].map(Functor[Element].map(element)(f))(g), events) ====
        observe(Functor[Element].map(element)(f.andThen(g)), events)
    }

  def testMapMethod: Property =
    for {
      element <- CoreGens.genElement(2).log("element")
      events  <- genEvents.log("events")
    } yield Result.all(
      List(
        observe(element.map(_ * 3), events) ==== observe(Functor[Element].map(element)(_ * 3), events),
        observe(div.onClick(1).map(_ * 3), events) ==== observe(div.onClick(3), events),
      )
    )

  def testBuilder: Result = {
    val event   = ClickEvent(ClickSource.Mouse, Position(1.px, 2.px), Set.empty, ClickCount(1))
    val element = div.onClick(1)(text("a")).flex(text("b"), div).onClick(2)
    observe(element, List(event)) ====
      Observed.Div(
        Style.empty.flex,
        Some(List(Some(2))),
        List(Observed.Text("a"), Observed.Text("b"), Observed.Div(Style.empty, None, List.empty)),
      )
  }

  def testOnClickWith: Property =
    for {
      event <- CoreGens.genClickEvent.log("event")
    } yield observe(
      div.onClickWith(click => Option.when(click.source === ClickSource.Mouse)(click.count.value)),
      List(event),
    ) ==== Observed.Div(
      Style.empty,
      Some(List(Option.when(event.source === ClickSource.Mouse)(event.count.value))),
      List.empty,
    )

  def testButton: Result =
    observe(button("+"), List.empty) ==== Observed.Div(Style.empty, None, List(Observed.Text("+")))

  private def keyOf(element: Element[Int]): Option[Key] = element match {
    case Element.Keyed(key, _) => key.some
    case Element.Div(_, _, _) | Element.Text(_) | Element.Mapped(_, _) | Element.Memo(_, _, _, _) => none
  }

  final case class RowId(value: Long)
  given toKeyRowId: ToKey[RowId] with {
    override def toKey(a: RowId): Key = Key.Number(a.value)
  }

  def testKey: Result = Result.all(
    List(
      keyOf(div.key(3)) ==== Some(Key.Number(3L)),
      keyOf(text("a").key(4L)) ==== Some(Key.Number(4L)),
      keyOf(div.onClick(1).key(Key("header"))) ==== Key.from("header").toOption,
      keyOf(div.key(RowId(5L))) ==== Some(Key.Number(5L)),
      Result.assert(!scala.compiletime.testing.typeChecks("""div.key(1).flex""")).log("a style after the key"),
      Result.assert(!scala.compiletime.testing.typeChecks("""div.key("a")""")).log("a String as a key"),
    )
  )

  private def siteOf(element: Element[Int]): Option[MemoSite[?]] = element match {
    case Element.Memo(site, _, _, _) => site.some
    case Element.Div(_, _, _) | Element.Text(_) | Element.Mapped(_, _) | Element.Keyed(_, _) => none
  }

  def testMemo: Result = {
    val calls   = new java.util.concurrent.atomic.AtomicInteger(0)
    val element = memo(7) { n =>
      val _ = calls.incrementAndGet()
      button(n.show).onClick(n)
    }
    val before  = calls.get
    Result.all(
      List(
        before ==== 0,
        observe(element, List.empty) ==== observe(button("7").onClick(7), List.empty),
        calls.get ==== 1,
      )
    )
  }

  private def samePlace(a: Element[Int], b: Element[Int]): Option[Boolean] =
    (siteOf(a), siteOf(b)).mapN(_.isSamePlace(_))

  def testMemoSite: Result = {
    def row(n: Int): Element[Int] = memo(n)(n => text(n.show))
    Result.all(
      List(
        samePlace(row(1), row(2)) ==== Some(true),
        samePlace(memo(1)(n => text(n.show)), memo(1)(n => text(n.show))) ==== Some(false),
      )
    )
  }

  private def generic[A](a: A)(using cats.Eq[A], MemoSite[A]): Element[Int] = memo(a)(_ => text("generic"))

  def testGenericMemo: Result = Result.all(
    List(
      samePlace(generic(1), generic("a")) ==== Some(false),
      // The same function with a `MemoSite` compiles, so the 2 checks after it fail only because of the missing one.
      Result
        .assert(
          scala
            .compiletime
            .testing
            .typeChecks("def f[A](a: A)(using cats.Eq[A], MemoSite[A]): Element[Int] = memo(a)(_ => text(\"a\"))")
        )
        .log("a memo with a MemoSite"),
      Result
        .assert(
          !scala
            .compiletime
            .testing
            .typeChecks("def f[A](a: A)(using cats.Eq[A]): Element[Int] = memo(a)(_ => text(\"a\"))")
        )
        .log("a memo of a type parameter without a MemoSite"),
      Result
        .assert(
          !scala
            .compiletime
            .testing
            .typeChecks("def f[A](a: List[A])(using cats.Eq[A]): Element[Int] = memo(a)(_ => text(\"a\"))")
        )
        .log("a memo of a list of a type parameter without a MemoSite"),
    )
  )

}
