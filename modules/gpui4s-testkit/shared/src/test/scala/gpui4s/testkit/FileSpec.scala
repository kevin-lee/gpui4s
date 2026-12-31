package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** `Cmd.readFile` and `Cmd.saveFile` with the reference backend, as on the desktop and as in a browser.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object FileSpec extends Properties {

  override def tests: List[Test] = List(
    example("each command to read gives its range to the backend, and the app works in the meantime", testRanges),
    example("a content and each error give their message", testRead),
    example("a folder gives an error, and the backend reads nothing", testFolder),
    example("saving asks for the place, writes the content and gives the path", testSave),
    example("a cancel writes nothing and is no error", testCancel),
    example("each problem of saving is a typed error", testSaveErrors),
    example("in a browser, saving is a download with no dialog", testDownload),
    example("a close asks only while the platform writes, and not while the dialog is open", testClose),
    example("without askBeforeClose, a close during the writing asks nothing", testCloseWithoutQuestion),
    example("an exception in the function of a file is reported, and the app continues", testThrows),
    example("a second answer of the platform is ignored", testTwice),
  )

  final private case class App(backend: ReferenceBackend, errors: AtomicReference[List[RuntimeError]]) {

    def run(name: String): Unit = backend
      .tree
      .actions
      .collectFirst { case (node, _) => node }
      .foreach(node => backend.send(List(Event.ActionCalled(node, Action(name)))))

    def read(result: Either[FileReadError, FileContent]): Unit = {
      backend.answerRead(result)
      val _ = backend.runWake()
    }

    def write(result: Either[FileSaveError, Unit]): Unit = {
      backend.answerWrite(result)
      val _ = backend.runWake()
    }

    def log: List[String] =
      backend.tree.nodes.values.collect { case ReferenceNode.Text(text) => text }.toList
  }

  private def startWith(backend: ReferenceBackend)(commands: (String, Cmd[Id, String])*): App = {
    val app  = App(backend, new AtomicReference(List.empty))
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

  private def start(commands: (String, Cmd[Id, String])*): App = startWith(ReferenceBackend.create())(commands*)

  private val file: PickedFile = PickedFile(FilePlace.Browser(FileId(1L), "한글 파일.txt"), ByteCount(9L), FileKind.File)

  private val path: FilePath = FilePath("/tmp/새 폴더/목록 1.txt")

  private val content: FileContent = FileContent.ofText("하나\n둘")

  private def readMessage(result: Either[FileReadError, FileContent]): String =
    result.fold(error => s"error ${error.show}", _.text)

  private def done(result: SaveResult): String = result.show

  private def saveMessage(result: Either[FileSaveError, SaveResult]): String = result.fold(_.show, _.show)

  private val read: Cmd[Id, String] = Cmd.readFile(file)(readMessage)
  private val save: Cmd[Id, String] = Cmd.saveFile(SaveOptions.named("목록 1.txt"), content)(saveMessage)

  def testRanges: Result = {
    val app = start(
      "all"  -> read,
      "more" -> Cmd.readFileUpTo(file, 100.mb)(readMessage),
      "part" -> Cmd.readFilePart(file, 1.mb, 2.mb)(readMessage),
    )
    List("all", "more", "part", "other").foreach(app.run(_))
    Result.all(
      List(
        app.backend.reads ==== List(
          FileRead(file, ReadRange.Whole(64.mb)),
          FileRead(file, ReadRange.Whole(100.mb)),
          FileRead(file, ReadRange.Part(1.mb, 2.mb)),
        ),
        app.log ==== List("other"),
      )
    )
  }

  def testRead: Result = {
    val app    = start("read" -> read)
    val errors = List(FileReadError.TooLarge(2.mb, 1.mb), FileReadError.NotReadable("gone"))
    (content.asRight :: errors.map(_.asLeft)).foreach { result =>
      app.run("read")
      app.read(result)
    }
    Result.all(
      List(
        app.log ==== List(("하나\n둘" :: errors.map(error => s"error ${error.show}")).mkString("; ")),
        app.errors.get ==== List.empty,
      )
    )
  }

  def testFolder: Result = {
    val app = start("read" -> Cmd.readFile(file.copy(kind = FileKind.Folder))(readMessage))
    app.run("read")
    Result.all(List(app.backend.reads ==== List.empty, app.log ==== List("error IsFolder")))
  }

  def testSave: Result = {
    val app     = start("save" -> save)
    app.run("save")
    val dialogs = app.backend.dialogs
    app.backend.answerDialog(List(path).some.asRight)
    val writes  = app.backend.writes
    app.run("other")
    app.write(().asRight)
    Result.all(
      List(
        dialogs ==== List(FileDialog.SaveFile(RequestId(1L), SaveOptions.named("목록 1.txt"))),
        writes ==== List(FileWrite(path, content)),
        app.log ==== List(s"other; ${done(SaveResult.Saved(path))}"),
        app.backend.downloads ==== List.empty,
        app.errors.get ==== List.empty,
      )
    )
  }

  def testCancel: Result = {
    val app = start("save" -> save)
    List(none, List.empty[FilePath].some).foreach { answer =>
      app.run("save")
      app.backend.answerDialog(answer.asRight)
    }
    Result.all(
      List(
        app.log ==== List("Cancelled; Cancelled"),
        app.backend.writes ==== List.empty,
        app.errors.get ==== List.empty,
      )
    )
  }

  def testSaveErrors: Result = {
    val app    = start("save" -> save)
    val broken = FileSaveError.NotWritten("목록 1.txt", "the disk is full")
    app.run("save")
    app.backend.answerDialog(FileDialogError.Failed("no dialog").asLeft)
    app.run("save")
    app.backend.answerDialog(List(path).some.asRight)
    app.write(broken.asLeft)
    val errors = List(FileSaveError.NoPlace(FileDialogError.Failed("no dialog")), broken)
    Result.all(List(app.log ==== List(errors.map(_.show).mkString("; ")), app.errors.get ==== List.empty))
  }

  def testDownload: Result = {
    val app = startWith(ReferenceBackend.browser())(
      "save"    -> save.askBeforeClose,
      "no name" -> Cmd.saveFile(SaveOptions.default, content)(saveMessage),
    )
    List("save", "no name").foreach(app.run(_))
    Result.all(
      List(
        app.backend.dialogs ==== List.empty,
        app.backend.downloads ==== List("목록 1.txt" -> content, "download" -> content),
        app.log ==== List(List("목록 1.txt", "download").map(name => done(SaveResult.Downloading(name))).mkString("; ")),
        app.errors.get ==== List.empty,
      )
    )
  }

  def testClose: Result = {
    val app      = start("save" -> save.askBeforeClose)
    app.run("save")
    val inDialog = app.backend.tree.closeQuestion
    app.backend.answerDialog(List(path).some.asRight)
    val writing  = app.backend.tree.closeQuestion
    app.write(().asRight)
    (inDialog, writing, app.backend.tree.closeQuestion) ==== ((none, CloseQuestion.default.some, none))
  }

  def testCloseWithoutQuestion: Result = {
    val app = start("save" -> save)
    app.run("save")
    app.backend.answerDialog(List(path).some.asRight)
    Result.all(List(app.backend.writes.length ==== 1, app.backend.tree.closeQuestion ==== none))
  }

  def testThrows: Result = {
    val app = start(
      "read" -> Cmd.readFile(file)(_ => sys.error("read")),
      "save" -> Cmd.saveFile(SaveOptions.default, content)(_ => sys.error("save")),
    )
    app.run("read")
    app.read(content.asRight)
    app.run("save")
    app.backend.answerDialog(none.asRight)
    app.run("save")
    app.backend.answerDialog(List(path).some.asRight)
    app.write(().asRight)
    app.run("other")
    Result.all(
      List(
        app.log ==== List("other"),
        app.errors.get.reverse.collect { case RuntimeError.AppFailed(function, _) => function } ====
          List(AppFunction.ReadFileToMsg, AppFunction.SaveFileToMsg, AppFunction.SaveFileToMsg),
      )
    )
  }

  /** A `FileAccess` must answer one time. */
  def testTwice: Result = {
    val answers  = new AtomicReference(List.empty[Either[FileReadError, FileContent] => Unit])
    val backend  = ReferenceBackend.create()
    val changed  = new Backend {
      export backend.{apply, missing, protocolVersion, start, wake}

      override def files: FileAccess = new FileAccess {
        override def read(file: PickedFile, range: ReadRange)(
          onDone: Either[FileReadError, FileContent] => Unit
        ): Unit                         = {
          val _ = answers.updateAndGet(onDone :: _)
        }
        override def saving: FileSaving = backend.files.saving
      }
    }
    val messages = new AtomicReference(List.empty[String])
    val _        = Runtime.start(
      Program[Id, Int, String](
        (0, Cmd.readFile(file)(readMessage)),
        (msg, model) => {
          val _ = messages.updateAndGet(msg :: _)
          (model, Cmd.none)
        },
        _ => div,
        _ => Sub.none,
      ),
      WindowOptions("test", 300.px, 200.px),
      CloseQuestion.default,
      _ => List.empty,
      _ => List.empty,
      _ => List.empty,
      changed,
    )(_ => ())
    backend.send(List(Event.WindowOpened(WindowId(1L))))
    answers.get.foreach { onDone =>
      onDone(content.asRight)
      onDone(FileReadError.IsFolder.asLeft)
    }
    val _        = backend.runWake()
    messages.get ==== List("하나\n둘")
  }

}
