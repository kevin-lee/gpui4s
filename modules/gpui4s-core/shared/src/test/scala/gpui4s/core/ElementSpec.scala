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

}
