package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** Drag and drop with the reference backend: what the backend knows, and which message a drop gives.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object DragDropSpec extends Properties {

  override def tests: List[Test] = List(
    example("DragType.files gets the paths of files from another app, next to other kinds", testFiles),
    example("files with no handler, or with a different kind of the same name, are reported", testFilesWithNoTarget),
    example("without files from outside, the first target is reported one time", testMissingFiles),
    example("a drop gives the value of the dragged element to the target", testDrop),
    example("the value and the message go through map, a memo and a row of a list", testInside),
    example("a target gets the drop of the kind that it has a handler for", testKinds),
    example("the handler gets the places, and None sends no message", testEvent),
    example("2 kinds with the same name are different, and the runtime reports it", testSameName),
    example("a drop of an element that is gone or that nobody can drag is reported", testGone),
    example("only a changed kind crosses, and a new value does not", testCommands),
  )

  private val CardDrag: DragType[Int]    = DragType("card")
  private val FileDrag: DragType[String] = DragType("file")

  final private case class App(backend: ReferenceBackend, errors: AtomicReference[List[RuntimeError]]) {

    private def nodes(accepts: ReferencePresentation => Boolean): List[NodeId] =
      backend
        .tree
        .presentations
        .toList
        .filter { case (_, shown) => accepts(shown) }
        .map { case (id, _) => id }
        .sortBy(
          _.value
        )

    def sources: List[NodeId] = nodes(_.drag.isDefined)

    def targets: List[NodeId] = nodes(_.drops.nonEmpty)

    def drop(source: NodeId, target: NodeId): Unit = backend.send(
      List(Event.Dropped(target, source, at(5, 6), Bounds(at(1, 2), 30.px, 40.px), Set(ModifierKey.Alt)))
    )

    /** Drops each source on each target. */
    def dropAll(): Unit =
      sources.flatMap(source => targets.map((source, _))).foreach { case (source, target) => drop(source, target) }

    def model: Option[String] = backend
      .shape(WindowId(1L))
      .toList
      .flatMap(_.nodes)
      .collect {
        case TreeShape.Node(_, TreeShape.Content.Text(content), _, _) => content
      }
      .lastOption
  }

  private def at(x: Int, y: Int): Position = Position(x.px, y.px)

  /** Each message goes to the end of the model, and the last text of the window shows the model. */
  private def start(view: Element[String]): App = startWith(ReferenceBackend.create())(view)

  private def startWith(backend: ReferenceBackend)(view: Element[String]): App = {
    val app = App(backend, new AtomicReference(List.empty))
    val _   = Runtime.start(
      Program[Id, String, String](
        ("", Cmd.none),
        (msg, model) => (s"$model[$msg]", Cmd.none),
        model => div(view, text(model)),
        _ => Sub.none,
      ),
      WindowOptions("test", 300.px, 200.px),
      CloseQuestion.default,
      _ => List.empty,
      _ => List.empty,
      app.backend,
    ) { error =>
      val _ = app.errors.updateAndGet(error :: _)
    }
    app.backend.send(List(Event.WindowOpened(WindowId(1L))))
    app.backend.drawFrame()
    app
  }

  def testDrop: Result = {
    val app = start(div(div.draggable(CardDrag, 7), div.onDrop(CardDrag)(id => show"card $id")))
    app.dropAll()
    Result.all(List(app.model ==== "[card 7]".some, app.errors.get ==== List.empty))
  }

  def testInside: Result = {
    val app = start(
      div(
        memo(3)(number => div.draggable(CardDrag, number)),
        virtualList(Vector(1, 2), 20.px)(identity)(number => div.draggable(CardDrag, number)),
        div.onDrop(CardDrag)(_ + 1).map(number => show"next $number"),
      )
    )
    app.dropAll()
    // The rows come after the other elements.
    Result.all(List(app.model ==== "[next 4][next 2][next 3]".some, app.errors.get ==== List.empty))
  }

  def testKinds: Result = {
    val app   = start(
      div(
        div.draggable(CardDrag, 1),
        div.draggable(CardDrag, 9).draggable(FileDrag, "a"),
        div
          .onDrop(CardDrag)(_ => "old")
          .onDrop(FileDrag)(name => s"file $name")
          .onDrop(CardDrag)(id => show"card $id"),
      )
    )
    app.dropAll()
    val kinds = app.targets.flatMap(app.backend.tree.presentations.get(_).toList.flatMap(_.drops))
    Result.all(
      List(app.model ==== "[card 1][file a]".some, kinds ==== List("file", "card"), app.errors.get ==== List.empty)
    )
  }

  def testEvent: Result = {
    val seen = new AtomicReference(List.empty[DropEvent])
    val app  = start(
      div(
        div.draggable(CardDrag, 1),
        div.onDropWith(CardDrag) { (_, event) =>
          val _ = seen.updateAndGet(event :: _)
          none[String]
        },
      )
    )
    app.dropAll()
    Result.all(
      List(
        seen.get ==== List(DropEvent(at(5, 6), Bounds(at(1, 2), 30.px, 40.px), Set(ModifierKey.Alt))),
        app.model ==== "".some,
        app.errors.get ==== List.empty,
      )
    )
  }

  private val file: FilePath = FilePath("/tmp/한글 파일.txt")

  private def dropFiles(app: App): Unit = app.targets.foreach { target =>
    app
      .backend
      .send(
        List(Event.FilesDropped(target, List(file, FilePath("/b")), at(5, 6), Bounds(at(1, 2), 3.px, 4.px), Set.empty))
      )
  }

  def testFiles: Result = {
    val target = div.onDrop(CardDrag)(id => show"card $id").onDropWith(DragType.files) { (files, event) =>
      s"${files.map(_.name).mkString(",")} at ${event.position.x.value.toInt.show}".some
    }
    val app    = start(div(div.draggable(CardDrag, 1), target))
    dropFiles(app)
    app.dropAll()
    Result.all(List(app.model ==== "[한글 파일.txt,b at 5][card 1]".some, app.errors.get ==== List.empty))
  }

  def testFilesWithNoTarget: Result = {
    val other: DragType[String] = DragType(DragType.files.name)
    val gone                    = start(div(div.onDrop(CardDrag)(_.toString)))
    val same                    = start(div(div.onDrop(other)(identity)))
    dropFiles(gone)
    dropFiles(same)
    Result.all(
      List(
        gone.errors.get ==== gone.targets.map(RuntimeError.HandlerNotFound(_)),
        same.errors.get ==== List(RuntimeError.DragTypesDiffer(DragType.files.name)),
        (gone.model, same.model) ==== (("".some, "".some)),
      )
    )
  }

  def testMissingFiles: Result = {
    val backend = ReferenceBackend.without(Set(PlatformFeature.OutsideFiles))
    // The list makes its rows later, and each row is a target.
    val app     = startWith(backend)(
      div(
        div.onDrop(CardDrag)(_.toString),
        virtualList(Vector(1, 2, 3), 20.px)(identity)(_ => div.onDrop(DragType.files)(_ => "files")),
      )
    )
    val none    = startWith(ReferenceBackend.without(Set(PlatformFeature.OutsideFiles)))(div.onDrop(CardDrag)(_.show))
    app.dropAll()
    Result.all(
      List(
        app.targets.length ==== 4,
        app.errors.get ==== List(RuntimeError.NotSupported(PlatformFeature.OutsideFiles)),
        none.errors.get ==== List.empty,
      )
    )
  }

  def testSameName: Result = {
    val other: DragType[String] = DragType("card")
    val app                     = start(div(div.draggable(CardDrag, 1), div.onDrop(other)(name => name)))
    app.dropAll()
    Result.all(
      List(
        app.model ==== "".some,
        app.errors.get ==== List(RuntimeError.DragTypesDiffer("card")),
        Result.assert(RuntimeError.DragTypesDiffer("card").message.contains("card")),
      )
    )
  }

  def testGone: Result = {
    val app    = start(div(div.draggable(CardDrag, 1), div.onDrop(CardDrag)(_.toString)))
    val gone   = NodeId(99L)
    val target = app.targets.headOption.getOrElse(gone)
    app.drop(gone, target)
    app.drop(target, target)
    app.sources.foreach(source => app.drop(source, source))
    Result.all(
      List(
        app.model ==== "".some,
        app.errors.get.reverse ==== List(gone, target, app.sources.headOption.getOrElse(gone))
          .map(RuntimeError.HandlerNotFound(_)),
      )
    )
  }

  def testCommands: Result = {
    def commands(from: Element[Int], to: Element[Int]): List[(Option[String], List[String])] =
      RenderedTree.update(RenderedTree.create(div(from)).tree, div(to)).commands.map {
        case Command.SetDragDrop(_, drag, drops) => (drag, drops)
        case other => (other.show.some, List.empty)
      }
    val card = div.draggable(CardDrag, 1).onDrop(FileDrag)(_ => 1)
    Result.all(
      List(
        commands(card, div.draggable(CardDrag, 2).onDrop(FileDrag)(_ => 2)) ==== List.empty,
        commands(card, card.onDrop(CardDrag)(_ => 1)) ==== List(("card".some, List("file", "card"))),
        commands(card, div) ==== List((none, List.empty)),
        commands(div, card) ==== List(("card".some, List("file"))),
      )
    )
  }

}
