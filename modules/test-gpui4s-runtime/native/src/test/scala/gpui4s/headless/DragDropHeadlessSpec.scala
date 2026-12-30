package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

/** A person drags a card from one column to another one in a GPUI window.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object DragDropHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("a card moves to the column where a person drops it, and a copy shows during the drag", testMove),
    example("a click is no drag, and Escape ends a drag", testNoDrop),
  )

  private enum Msg {
    case Move(card: Int, column: Int)
    case Clicked(card: Int)
  }

  private val CardDrag: DragType[Int] = DragType("card")

  /** @param columns the column of each card
    * @param clicked the cards that a person clicked
    */
  final private case class Model(columns: Map[Int, Int], clicked: List[Int])

  /** 2 columns of 100 x 200 pixels. Each card has 100 x 20 pixels. */
  private object BoardApp extends AppEntry[Id, Model, Msg] {
    override def window: WindowOptions = WindowOptions("board", 300.px, 200.px)

    override def program: Program[Id, Model, Msg] = Program(
      init = (Model(Map(1 -> 0, 2 -> 0), List.empty), Cmd.none),
      update = (msg, model) =>
        msg match {
          case Msg.Move(card, column) => (model.copy(columns = model.columns.updated(card, column)), Cmd.none)
          case Msg.Clicked(card) => (model.copy(clicked = card :: model.clicked), Cmd.none)
        },
      view = model =>
        div.flex(
          List(0, 1).map { column =>
            val cards = model.columns.toList.sorted.collect { case (card, `column`) => card }
            div
              .w(100.px)
              .h(200.px)
              .onDrop(CardDrag)(Msg.Move(_, column))
              .dragOver(Style.empty.bg(Color.rgb(0x90caf9)))(
                cards.map { card =>
                  button(show"card $card")
                    .h(20.px)
                    .draggable(CardDrag, card)
                    .onClick(Msg.Clicked(card))
                    .key(card)
                }*
              )
          } ::: List(text(show"clicked ${model.clicked.length}"))*
        ),
      subscriptions = _ => Sub.none,
    )
  }

  private def placeOf(app: HeadlessApp, label: String): Option[(Float, Float)] =
    app.bounds(label).map(bounds => (bounds.x, bounds.y))

  def testMove: Result = HeadlessApp.run(BoardApp) { app =>
    val dragged = List(app.pressAt(10f, 30f), app.dragTo(20f, 30f), app.dragTo(150f, 100f)).sequence_
    val copies  = app.drawnTexts.count(_ === "card 2")
    val dropped = app.releaseAt(150f, 100f)
    Result.all(
      List(
        (dragged, dropped) ==== ((().asRight, ().asRight)),
        copies ==== 2,
        app.drawnTexts ==== List("card 1", "card 2", "clicked 0"),
        placeOf(app, "card 1") ==== (0f, 0f).some,
        placeOf(app, "card 2") ==== (100f, 0f).some,
        Result.assert(app.treesAgree),
      )
    )
  }

  def testNoDrop: Result = HeadlessApp.run(BoardApp) { app =>
    val steps = List(
      app.click("card 1"),
      app.pressAt(10f, 30f),
      app.dragTo(20f, 30f),
      app.dragTo(150f, 100f),
      app.key("escape"),
      app.releaseAt(150f, 100f),
    ).sequence_
    Result.all(
      List(
        steps ==== ().asRight,
        app.drawnTexts ==== List("card 1", "card 2", "clicked 1"),
        placeOf(app, "card 2") ==== (0f, 20f).some,
      )
    )
  }

}
