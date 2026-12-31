package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** Actions and key bindings with the reference backend: which keys the backend gets, and what an action sends.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object ActionSpec extends Properties {

  override def tests: List[Test] = List(
    example("an action sends the message of its element, also through map, a memo and a row of a list", testMessage),
    example("the backend gets the key bindings at the start, and again only when they change", testBindings),
    example("the key bindings change with the model", testModel),
    example("a function for the key bindings that throws is reported, and the earlier ones stay", testThrows),
    example("the key bindings change also when view throws", testViewThrows),
    example("an action that no element handles any more is reported", testUnknown),
    property("random elements: the backend knows the actions of view(model)", testRandom),
  )

  private val Save: Action = Action("save")
  private val Open: Action = Action("open")

  private val save: KeyBinding = KeyBinding(Shortcut.secondary(KeyName("s")), Save)
  private val open: KeyBinding = KeyBinding(Shortcut.key(KeyName.Enter), Open)

  final private case class App(backend: ReferenceBackend, errors: AtomicReference[List[RuntimeError]]) {

    def call(node: NodeId, action: Action): Unit = backend.send(List(Event.ActionCalled(node, action)))

    /** The node that handles this action. */
    def nodeOf(action: Action): List[NodeId] =
      backend.tree.actions.toList.collect { case (id, actions) if actions.contains(action) => id }

    def texts: List[String] =
      backend.shape(WindowId(1L)).toList.flatMap(_.nodes).collect {
        case TreeShape.Node(_, TreeShape.Content.Text(content), _, _) => content
      }
  }

  /** The messages add to the model. */
  private def start(keyBindings: Int => List[KeyBinding])(view: Int => Element[Int]): App = {
    val app = App(ReferenceBackend.create(), new AtomicReference(List.empty))
    val _   = Runtime.start(
      Program[Id, Int, Int]((0, Cmd.none), (msg, model) => (model + msg, Cmd.none), view, _ => Sub.none),
      WindowOptions("test", 300.px, 200.px),
      CloseQuestion.default,
      keyBindings,
      _ => List.empty,
      _ => List.empty,
      app.backend,
    ) { error =>
      val _ = app.errors.updateAndGet(error :: _)
    }
    app.backend.send(List(Event.WindowOpened(WindowId(1L))))
    app
  }

  def testMessage: Result = {
    val app  = start(_ => List(save)) { model =>
      div(
        text(model.show),
        div.onAction(Save, 1).onAction(Open, 10),
        memo(0)(_ => textField("").onAction(Action("memo"), 50)).map(_ * 2),
        virtualList(Vector(7), 20.px)(identity)(n => div.onAction(Action("row"), n * 1000)),
      )
    }
    app.backend.drawFrame()
    val seen = List(Save, Open, Action("memo"), Action("row")).map { action =>
      app.nodeOf(action).foreach(app.call(_, action))
      app.texts.headOption
    }
    Result.all(List(seen ==== List("1", "11", "111", "7111").map(_.some), app.errors.get ==== List.empty))
  }

  def testBindings: Result = {
    val app     = start(_ => List(save, open))(model => div(text(model.show)).onAction(Save, 1).onAction(Open, 0))
    val first   = app.backend.tree.keyBindings
    val batches = app.backend.batches
    // The model stays the same, and then only the text changes.
    app.nodeOf(Open).foreach(app.call(_, Open))
    val same    = app.backend.batches
    app.nodeOf(Save).foreach(app.call(_, Save))
    val none    = start(_ => List.empty)(_ => div)
    Result.all(
      List(
        first ==== List(save, open),
        same ==== batches,
        app.backend.batches ==== batches + 1,
        app.backend.tree.keyBindings ==== List(save, open),
        none.backend.tree.keyBindings ==== List.empty,
      )
    )
  }

  def testModel: Result = {
    val app   = start(model => if (model === 1) List(open) else List(save))(_ => div.onAction(Save, 1))
    val nodes = app.nodeOf(Save)
    val seen  = List.fill(2) {
      nodes.foreach(app.call(_, Save))
      app.backend.tree.keyBindings
    }
    seen ==== List(List(open), List(save))
  }

  @SuppressWarnings(Array("org.wartremover.warts.Throw"))
  def testThrows: Result = {
    val cause  = new RuntimeException("no keys")
    val app    = start(model => if (model === 1) throw cause else List(save)) { model => // scalafix:ok
      div(text(model.show)).onAction(Save, 1)
    }
    app.nodeOf(Save).foreach(app.call(_, Save))
    val failed = (app.texts, app.backend.tree.keyBindings, app.errors.get)
    app.nodeOf(Save).foreach(app.call(_, Save))
    val broken = start(_ => throw cause)(_ => div(text("shown"))) // scalafix:ok
    val error  = RuntimeError.AppFailed(AppFunction.KeyBindings, cause)
    Result.all(
      List(
        failed ==== ((List("1"), List(save), List(error))),
        (app.texts, app.errors.get.length) ==== ((List("2"), 1)),
        // The app also starts.
        (broken.texts, broken.errors.get) ==== ((List("shown"), List(error))),
      )
    )
  }

  @SuppressWarnings(Array("org.wartremover.warts.Throw"))
  def testViewThrows: Result = {
    val cause = new RuntimeException("no view")
    val app   = start(model => if (model === 1) List(open) else List(save)) { model =>
      if (model === 1) throw cause else div.onAction(Save, 1) // scalafix:ok
    }
    app.nodeOf(Save).foreach(app.call(_, Save))
    Result.all(
      List(
        app.backend.tree.keyBindings ==== List(open),
        app.errors.get ==== List(RuntimeError.AppFailed(AppFunction.View, cause)),
      )
    )
  }

  def testUnknown: Result = {
    val app   = start(_ => List(save))(model => if (model === 0) div.onAction(Save, 1) else div)
    val nodes = app.nodeOf(Save)
    nodes.foreach(app.call(_, Open))
    nodes.foreach(app.call(_, Save))
    nodes.foreach(app.call(_, Save))
    app.errors.get ==== nodes.flatMap(node => List.fill(2)(RuntimeError.HandlerNotFound(node)))
  }

  def testRandom: Property =
    for {
      first  <- CoreGens.genElement(3).log("first")
      second <- CoreGens.genElement(3).log("second")
    } yield {
      val app                                           = start(_ => List.empty) { model =>
        div(button("next").onClick(1), (if (model === 0) first else second).map(_ => 0))
      }
      def actions(shape: TreeShape): List[List[Action]] = shape.nodes.map(_.actions)
      def agrees(model: Int): Result                    = {
        app.backend.drawFrame()
        val expected = TreeShape.ofView(div(button("next").onClick(1), if (model === 0) first else second))
        app.backend.shape(WindowId(1L)).map(actions) ==== actions(expected).some
      }
      val before                                        = agrees(0)
      app
        .backend
        .send(
          List(Event.Click(NodeId(2L), ClickSource.Mouse, Position(0.px, 0.px), Set.empty, ClickCount(1)))
        )
      Result.all(List(before, agrees(1)))
    }

}
