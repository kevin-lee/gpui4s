package gpui4s.testkit

import cats.Id
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** The file dialogs with the reference backend: what opens, and which message each answer gives.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object FileDialogSpec extends Properties {

  override def tests: List[Test] = List(
    example("each command opens its dialog with its options", testOptions),
    example("the paths, a cancel and each error give their message", testAnswers),
    example("a dialog for a new file gives one path", testSave),
    example("2 open dialogs get their own answers, and the app works in the meantime", testTwo),
    example("an answer with no question, and one for the clipboard, are reported", testUnknown),
    example("an exception in the function of a dialog is reported, and the app continues", testThrows),
    example("an answer after the end of the app changes nothing", testEnded),
  )

  final private case class App(backend: ReferenceBackend, errors: AtomicReference[List[RuntimeError]]) {

    /** Sends the message with this name. */
    def run(name: String): Unit = backend
      .tree
      .actions
      .collectFirst { case (node, _) => node }
      .foreach(node => backend.send(List(Event.ActionCalled(node, Action(name)))))

    def log: List[String] = backend.tree.nodes.values.collect { case ReferenceNode.Text(text) => text }.toList
  }

  private def start(commands: (String, Cmd[Id, String])*): App = {
    val app  = App(ReferenceBackend.create(), new AtomicReference(List.empty))
    val root = commands.foldLeft(div.onAction(Action("other"), "other")) {
      case (root, (name, _)) => root.onAction(Action(name), name)
    }
    val _    = Runtime.start(
      Program[Id, List[String], String](
        (List.empty, Cmd.none),
        (msg, model) =>
          commands.collectFirst { case (`msg`, cmd) => (model, cmd) }.getOrElse((model ::: List(msg), Cmd.none)),
        model => root(text(model.mkString("; "))),
        _ => Sub.none,
      ),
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

  private def message(result: Either[FileDialogError, Option[List[String]]]): String = result match {
    case Right(None) => "cancelled"
    case Right(Some(names)) => names.mkString("+")
    case Left(FileDialogError.Unavailable) => "unavailable"
    case Left(FileDialogError.NotAllowed) => "not allowed"
    case Left(FileDialogError.NotUnicode(path)) => s"not unicode $path"
    case Left(FileDialogError.Failed(reason)) => s"failed $reason"
  }

  private val open: Cmd[Id, String]    =
    Cmd.openFiles(OpenOptions.many.button("가져오기"))(result => message(result.map(_.map(_.map(_.name)))))
  private val folders: Cmd[Id, String] =
    Cmd.openFolders(OpenOptions.one)(result => message(result.map(_.map(_.map(_.name)))))
  private val save: Cmd[Id, String]    =
    Cmd.chooseSavePath(SaveOptions.named("a.txt").in(FilePath("/tmp")))(result =>
      message(result.map(_.map(path => List(path.name))))
    )

  private val file: FilePath = FilePath("/tmp/한글 파일.txt")

  private def picked(path: String): PickedFile =
    PickedFile(FilePlace.Path(FilePath(path)), ByteCount(1L), FileKind.File)

  def testOptions: Result = {
    val app = start("open" -> open, "folders" -> folders, "save" -> save)
    List("open", "folders", "save").foreach(app.run(_))
    Result.all(
      List(
        app.backend.dialogs ==== List(
          FileDialog.OpenFiles(RequestId(1L), OpenOptions(PathCount.Many, Some("가져오기"))),
          FileDialog.OpenFolders(RequestId(2L), OpenOptions(PathCount.One, None)),
          FileDialog.SaveFile(RequestId(3L), SaveOptions(Some(FilePath("/tmp")), Some("a.txt"))),
        ),
        app.log ==== List(""),
      )
    )
  }

  def testAnswers: Result = {
    val app     = start("open" -> open)
    val answers = List(
      Right(Some(List(picked(file.value), picked("/b")))),
      Right(None),
      Left(FileDialogError.Unavailable),
      Left(FileDialogError.NotUnicode("/tmp/\ufffd")),
      Left(FileDialogError.Failed("no dialog")),
      Left(FileDialogError.NotAllowed),
    )
    answers.foreach { answer =>
      app.run("open")
      app.backend.answerFiles(answer)
    }
    val lines   = "한글 파일.txt+b; cancelled; unavailable; not unicode /tmp/\ufffd; failed no dialog; not allowed"
    Result.all(List(app.log ==== List(lines), app.errors.get ==== List.empty, app.backend.dialogs ==== List.empty))
  }

  def testSave: Result = {
    val app = start("save" -> save)
    List(Right(Some(List(file))), Right(None), Right(Some(List.empty)), Left(FileDialogError.Unavailable)).foreach {
      answer =>
        app.run("save")
        app.backend.answerDialog(answer)
    }
    Result.all(
      List(app.log ==== List("한글 파일.txt; cancelled; cancelled; unavailable"), app.errors.get ==== List.empty)
    )
  }

  def testTwo: Result = {
    val app     = start("open" -> open, "save" -> save)
    List("open", "save", "other").foreach(app.run(_))
    val working = app.log
    app.backend.send(List(Event.PathsChosen(RequestId(2L), Right(Some(List(FilePath("/second")))))))
    app.backend.send(List(Event.FilesChosen(RequestId(1L), Right(Some(List(picked("/first")))))))
    Result.all(
      List(working ==== List("other"), app.log ==== List("other; second; first"), app.errors.get ==== List.empty)
    )
  }

  def testUnknown: Result = {
    val app    = start("open" -> open, "read" -> Cmd.readClipboard(_ => "clipboard"))
    val answer = Event.FilesChosen(RequestId(1L), Right(None))
    app.run("open")
    app.backend.send(List(answer, answer))
    app.run("read")
    app.backend.send(List(Event.PathsChosen(RequestId(2L), Right(None)), Event.FilesChosen(RequestId(2L), Right(None))))
    // The wrong answer does not take the question away.
    app.backend.answerClipboard(Right(None))
    Result.all(
      List(
        app.log ==== List("cancelled; clipboard"),
        app.errors.get.reverse ==== List(1L, 2L, 2L).map(id => RuntimeError.UnknownRequest(RequestId(id))),
      )
    )
  }

  def testThrows: Result = {
    val app = start("open" -> Cmd.openFiles(OpenOptions.one)(_ => sys.error("toMsg")))
    app.run("open")
    app.backend.answerFiles(Right(None))
    app.run("other")
    Result.all(
      List(
        app.log ==== List("other"),
        app.errors.get.collect { case RuntimeError.AppFailed(function, _) => function } ====
          List(AppFunction.FileDialogToMsg),
      )
    )
  }

  def testEnded: Result = {
    val app = start("open" -> open)
    app.run("open")
    app.backend.send(List(Event.WindowClosed(WindowId(1L))))
    app.backend.answerFiles(Right(None))
    Result.all(List(app.log ==== List(""), app.errors.get ==== List.empty))
  }

}
