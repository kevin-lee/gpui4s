package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** Popups, menus and tooltips with the reference backend: what the backend gets, and what a dismiss sends.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object PopupSpec extends Properties {

  override def tests: List[Test] = List(
    example("the functions for a place give the side, the alignment and the space", testPlacement),
    example("a popup is a child of its element, and it gets its layer before it shows", testOpen),
    example("a dismiss sends the message, also through map, a memo and a row of a list", testDismiss),
    example("a popup that moves keeps its node, and only its layer crosses", testMove),
    example("a popup that is open can get an onDismiss and lose it", testListen),
    example("a popup as the root is inside a div", testRoot),
    example("an item of a menu can have the focus, and the Tab key does not find it outside of the menu", testMenuItem),
    example("a dismiss of a popup that is gone is reported", testGone),
  )

  final private case class App(backend: ReferenceBackend, errors: AtomicReference[List[RuntimeError]]) {

    /** The nodes with a layer, in the order of their IDs. */
    def layers: List[(NodeId, Layer)] =
      backend.tree.presentations.toList.map { case (id, presentation) => (id, presentation.layer) }.sortBy {
        case (id, _) => id.value
      }

    def dismiss(): Unit = layers.foreach { case (id, _) => backend.send(List(Event.Dismissed(id))) }

    def texts: List[String] =
      backend.shape(WindowId(1L)).toList.flatMap(_.nodes).collect {
        case TreeShape.Node(_, TreeShape.Content.Text(content), _, _) => content
      }
  }

  /** The messages add to the model. */
  private def start(view: Int => Element[Int]): App = {
    val app = App(ReferenceBackend.create(), new AtomicReference(List.empty))
    val _   = Runtime.start(
      Program[Id, Int, Int]((0, Cmd.none), (msg, model) => (model + msg, Cmd.none), view, _ => Sub.none),
      WindowOptions("test", 300.px, 200.px),
      CloseQuestion.default,
      _ => List.empty,
      _ => List.empty,
      _ => List.empty,
      app.backend,
    ) { error =>
      val _ = app.errors.updateAndGet(error :: _)
    }
    app.backend.send(List(Event.WindowOpened(WindowId(1L))))
    app
  }

  def testPlacement: Result = {
    val at = Position(10.px, 20.px)
    Result.all(
      List(
        Placement.below ==== Placement.Beside(Side.Below, Alignment.Start, 4.px),
        Placement.above.center ==== Placement.Beside(Side.Above, Alignment.Center, 4.px),
        Placement.right.end.gap(0.px) ==== Placement.Beside(Side.Right, Alignment.End, 0.px),
        Placement.left.gap(8.px) ==== Placement.Beside(Side.Left, Alignment.Start, 8.px),
        Placement.at(at).center.end.gap(8.px) ==== Placement.At(at),
      )
    )
  }

  def testOpen: Result = {
    val closed = button("more")
    val open   = closed(popup(Placement.below).onDismiss(1)(text("hello")))
    val before = RenderedTree.create[Int](div(closed))
    val after  = RenderedTree.update(before.tree, div(open))
    val popups = after.commands.collect {
      case Command.CreateNode(id, NodeKind.Div) => id
    }
    val back   = RenderedTree.update(after.tree, div(closed))
    popups match {
      case id :: Nil =>
        Result.all(
          List(
            Result.assert(after.commands.contains(Command.SetLayer(id, Layer.Popup(Placement.below)))),
            // The window never shows it as a normal `div`.
            after.commands.collect {
              case Command.SetLayer(_, _) => "layer"; case Command.InsertChild(_, _, `id`) => "in"
            } ====
              List("layer", "in"),
            Result.assert(after.commands.contains(Command.SetListeners(id, Set(EventKind.Dismiss)))),
            Result.assert(back.commands.contains(Command.RemoveNode(id))),
          )
        )
      case _ => Result.failure.log(popups.show)
    }
  }

  def testDismiss: Result = {
    val app = start { model =>
      div(
        text(model.show),
        popup(Placement.below).onDismiss(1),
        memo(0)(_ => menu(Placement.above).onDismiss(50)).map(_ * 2),
        virtualList(Vector(7), 20.px)(identity)(n => div(popup(Placement.right).onDismiss(n * 1000))),
      )
    }
    app.backend.drawFrame()
    app.dismiss()
    Result.all(
      List(
        app.layers.map { case (_, layer) => layer } ==== List(
          Layer.Popup(Placement.below),
          Layer.Menu(Placement.above),
          Layer.Popup(Placement.right),
        ),
        app.texts.headOption ==== "7101".some,
        app.errors.get ==== List.empty,
      )
    )
  }

  def testMove: Result = {
    def view(placement: Placement): Element[Int] = div(popup(placement)(text("hello")))
    val before                                   = RenderedTree.create(view(Placement.below))
    val same                                     = RenderedTree.update(before.tree, view(Placement.below))
    val moved                                    = RenderedTree.update(before.tree, view(Placement.above))
    val closed                                   = RenderedTree.update(before.tree, div(div(text("hello"))))
    Result.all(
      List(
        same.commands ==== List.empty,
        moved.commands ==== List(Command.SetLayer(NodeId(2L), Layer.Popup(Placement.above))),
        closed.commands ==== List(Command.SetLayer(NodeId(2L), Layer.InLayout)),
      )
    )
  }

  def testListen: Result = {
    val plain  = popup(Placement.below)
    val before = RenderedTree.create[Int](div(plain))
    val got    = RenderedTree.update(before.tree, div(plain.onDismiss(1)))
    val lost   = RenderedTree.update(got.tree, div(plain))
    Result.all(
      List(
        got.commands ==== List(Command.SetListeners(NodeId(2L), Set(EventKind.Dismiss))),
        lost.commands ==== List(Command.SetListeners(NodeId(2L), Set.empty)),
      )
    )
  }

  def testRoot: Result = {
    val popups = List[Element[Int]](popup(Placement.below), menu(Placement.below), tooltip)
    def shape(element: Element[Int]): Result = {
      val rendering = RenderedTree.create(element)
      val reference = ReferenceTree.empty.applyAll(rendering.commands).toOption
      Result.all(
        List(
          reference.flatMap(TreeShape.ofReference(_, rendering.tree.root)) ==== TreeShape.ofView(element).some,
          reference.map(_.nodes.size) ==== 2.some,
        )
      )
    }
    // The root of a window stays the same node.
    val opened = RenderedTree.update(RenderedTree.create[Int](div(div)).tree, popup(Placement.below))
    Result.all(
      popups.map(shape) ::: List(
        opened.tree.root ==== NodeId(1L),
        opened.commands ==== List(Command.SetLayer(NodeId(2L), Layer.Popup(Placement.below))),
      )
    )
  }

  def testMenuItem: Result = Result.all(
    List(
      menuItem("Rename").focusOptions ==== FocusOptions(Focusability.Focusable, none),
      menuItem("Rename").children ==== List(text("Rename")),
      tooltip.bg(Color.rgb(0)).styles.presentation.layer ==== Layer.Tooltip,
    )
  )

  def testGone: Result = {
    val app    = start(model => if (model === 0) div(popup(Placement.below).onDismiss(1)) else div)
    val popups = app.layers.map { case (id, _) => id }
    app.dismiss()
    popups.foreach(id => app.backend.send(List(Event.Dismissed(id))))
    Result.all(
      List(
        popups.length ==== 1,
        app.layers ==== List.empty,
        app.errors.get ==== popups.map(RuntimeError.HandlerNotFound(_))
      )
    )
  }

}
