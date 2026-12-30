package board

import board.Board.*
import cats.Id
import cats.syntax.all.*
import gpui4s.core.CanvasSize
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

/** Tests the pure functions of the example, with no window.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object BoardSpec extends Properties {

  override def tests: List[Test] = List(
    property("a move keeps all cards, and changes only the place and the column of one", testMoveKeeps),
    property("a card goes directly before or after the card of the drop", testMovePlace),
    example("a move to a card that does not exist changes nothing", testMoveNowhere),
    example("a drop on the upper half goes before the card, and on the lower half after it", testHalves),
    example("Add makes a card from a text that is not blank", testAdd),
    example("each choice of the menu closes it", testMenu),
    property("each bar of the chart is inside the canvas, and its height fits the number", testChart),
  )

  private def after(messages: Msg*): Model =
    messages.foldLeft(initial) { (model, msg) =>
      val (next, _) = update[Id](msg, model)
      next
    }

  private def genId: Gen[Int] = Gen.int(Range.linear(1, initial.cards.length))

  private def genColumn: Gen[Column] = Gen.elementUnsafe(Column.values.toList)

  private def genPlace: Gen[Place] = Gen.choice1(
    genColumn.map(Place.EndOf(_)),
    genId.map(Place.Before(_)),
    genId.map(Place.After(_)),
  )

  def testMoveKeeps: Property =
    for {
      card  <- genId.log("card")
      place <- genPlace.log("place")
    } yield {
      val next                                    = after(Msg.Move(card, place)).cards
      def others(cards: List[Card]): List[Card]   = cards.filterNot(_.id === card)
      def titles(cards: List[Card]): List[String] = cards.map(_.title).sorted
      Result.all(
        List(
          others(next) ==== others(initial.cards),
          titles(next) ==== titles(initial.cards),
        )
      )
    }

  def testMovePlace: Property =
    for {
      card    <- genId.log("card")
      target  <- genId.filter(_ =!= card).log("target")
      isAfter <- Gen.boolean.log("isAfter")
    } yield {
      val next   = after(Msg.Move(card, if (isAfter) Place.After(target) else Place.Before(target)))
      val column = next.cards.find(_.id === target).map(_.column)
      val ids    = column.toList.flatMap(cardsOf(next, _)).map(_.id)
      val pair   = if (isAfter) List(target, card) else List(card, target)
      Result.assert(ids.containsSlice(pair)).log(ids.show)
    }

  def testMoveNowhere: Result = Result.all(
    List(
      after(Msg.Move(1, Place.Before(99))) ==== initial,
      after(Msg.Move(99, Place.Before(1))) ==== initial,
      after(Msg.Move(1, Place.After(1))) ==== initial,
    )
  )

  def testHalves: Result = {
    val target            = Bounds(Position(10.px, 100.px), 200.px, 40.px)
    def at(y: Int): Place = placeAt(7, DropEvent(Position(50.px, y.px), target, Set.empty))
    Result.all(
      List(
        at(101) ==== Place.Before(7),
        at(119) ==== Place.Before(7),
        at(121) ==== Place.After(7),
      )
    )
  }

  def testAdd: Result = {
    val added = after(Msg.ChangeDraft("  새 카드 "), Msg.Add)
    Result.all(
      List(
        cardsOf(added, Column.ToDo).lastOption.map(card => (card.id, card.title)) ==== Some((6, "새 카드")),
        added.draft ==== "",
        after(Msg.ChangeDraft("  "), Msg.Add).cards ==== initial.cards,
      )
    )
  }

  def testMenu: Result = {
    val open    = Msg.ToggleMenu(2)
    val choices =
      List(Msg.Move(2, Place.EndOf(Column.Done)), Msg.ToggleImportant(2), Msg.Remove(2), Msg.CloseMenu, open)
    Result.all(
      List(
        after(open).menu ==== Some(2),
        after(open, Msg.ToggleMenu(3)).menu ==== Some(3),
        after(open, Msg.ToggleImportant(2)).cards.filter(_.important).map(_.id) ==== List(2),
        after(open, Msg.Remove(2)).cards.map(_.id) ==== List(1, 3, 4, 5),
      ) ::: choices.map(after(open, _).menu ==== None)
    )
  }

  def testChart: Property =
    for {
      counts <- Gen.int(Range.linear(0, 20)).list(Range.singleton(3)).log("counts")
      width  <- Gen.int(Range.linear(100, 1000)).log("width")
    } yield {
      val height  = 120f
      val bars    = chart(Column.values.toList.zip(counts), CanvasSize(width.toFloat, height)).collect {
        case bar: Paint.Rectangle => bar
      }
      val tallest = bars.map(_.height.value).maxOption.getOrElse(0f)
      val most    = counts.maxOption.getOrElse(0).max(1)
      Result.all(
        List(
          bars.length ==== 3,
          Result.assert(
            bars.forall(bar => bar.origin.x.value >= 0f && bar.origin.x.value + bar.width.value <= width.toFloat)
          ),
          Result.assert(
            bars.forall(bar => bar.origin.y.value >= 0f && bar.origin.y.value + bar.height.value <= height)
          ),
          Result.assert(
            bars.zip(counts).forall {
              case (bar, count) => Math.abs(bar.height.value - tallest * count.toFloat / most.toFloat) < 0.01f
            }
          ),
        )
      )
    }

}
