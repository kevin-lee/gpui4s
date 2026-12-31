package files

import cats.syntax.all.*
import files.Files.{Content, Dialog, Entry, Model, Msg}
import gpui4s.core.{FileId, FilePlace}
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

/** The functions of the example with no window.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object FilesSpec extends Properties {

  override def tests: List[Test] = List(
    property("a text with n lines has n lines, with and without a line break at the end", testCount),
    example("the name in the save dialog is the title", testName),
    example("only one dialog is open at a time", testOneDialog),
    example("a cancel and each error of a dialog change only the status", testNoFile),
    example("each added file is read, and the status shows the end", testRead),
    example("a file that comes again replaces its first entry", testAgain),
    example("the saved text has the title and the files", testText),
  )

  private def at(path: String): PickedFile =
    PickedFile(FilePlace.Path(FilePath(path)), ByteCount(3L), FileKind.File)

  private def inBrowser(id: Long, name: String): PickedFile =
    PickedFile(FilePlace.Browser(FileId(id), name), ByteCount(3L), FileKind.File)

  private val korean: PickedFile = at("/tmp/새 폴더/한글 파일.txt")

  private def after(model: Model, msgs: Msg*): Model =
    msgs.foldLeft(model)((model, msg) => Files.update(msg, model)._1)

  def testCount: Property =
    for {
      lines <- Gen.string(Gen.element1('a', '한', ' '), Range.linear(1, 5)).list(Range.linear(1, 20)).forAll
    } yield Result.all(
      List(
        Files.countLines(lines.mkString("\n")) ==== lines.length,
        Files.countLines(lines.map(line => s"$line\n").mkString) ==== lines.length,
        Files.countLines("") ==== 0,
      )
    )

  def testName: Result =
    List("", "한글 목록").map(title => Files.fileName(after(Files.initial, Msg.ChangeTitle(title)))) ====
      List("files.txt", "한글 목록.txt")

  def testOneDialog: Result = {
    val (open, first)   = Files.update(Msg.Open, Files.initial)
    val (again, second) = Files.update(Msg.SaveAs, open)
    Result.all(
      List(
        open.dialog ==== Dialog.Open,
        Result.assert(first.actions.length === 1L).log("no dialog opens"),
        again ==== open,
        Result.assert(second.actions.isEmpty).log("a second dialog opens"),
      )
    )
  }

  def testNoFile: Result = {
    val open = after(Files.initial, Msg.Open)
    Result.all(
      List[(Msg, String)](
        Msg.Opened(None.asRight)                                 -> "Open: cancelled",
        Msg.Opened(FileDialogError.Unavailable.asLeft)           -> "Open: this platform does not have this dialog",
        Msg.Opened(FileDialogError.NotUnicode("/\ufffd").asLeft) -> "Open: the path is not valid Unicode: /\ufffd",
        Msg.Opened(FileDialogError.NotAllowed.asLeft) -> "Open: the browser allows it only after a click or a key",
        Msg.Saved(SaveResult.Cancelled.asRight)       -> "Save: cancelled",
        Msg.Saved(SaveResult.Saved(FilePath("/a/목록.txt")).asRight)                 -> "Saved: 목록.txt",
        Msg.Saved(SaveResult.Downloading("목록.txt").asRight)                        -> "The browser downloads: 목록.txt",
        Msg.Saved(FileSaveError.NoPlace(FileDialogError.Failed("no disk")).asLeft) -> "Save: no disk",
        Msg.Saved(FileSaveError.NotWritten("목록.txt", "no disk").asLeft)            -> "Not saved: 목록.txt: no disk",
      ).map { case (msg, status) => after(open, msg) ==== Files.initial.copy(status = status) }
    )
  }

  def testRead: Result = {
    val files          = List(korean, inBrowser(1L, "큰 파일"), inBrowser(2L, "폴더"), inBrowser(3L, "없음"))
    val (reading, cmd) = Files.update(Msg.Add(files), Files.initial)
    val results        = List(
      FileContent.ofText("하나\n둘").asRight,
      FileReadError.TooLarge(100.mb, 64.mb).asLeft,
      FileReadError.IsFolder.asLeft,
      FileReadError.NotReadable("gone").asLeft,
    )
    val all            = after(reading, files.zip(results).map { case (file, result) => Msg.Read(file, result) }*)
    Result.all(
      List(
        cmd.actions.length ==== 4L,
        reading.status ==== "Reading",
        after(reading, Msg.Read(korean, FileContent.ofText("하나").asRight)).status ==== "Reading",
        all.status ==== "Files: 4",
        all.entries.map(_.content) ==== List(
          Content.Lines(2),
          Content.Failed("104857600 bytes are more than 67108864"),
          Content.Failed("a folder"),
          Content.Failed("cannot be read"),
        ),
      )
    )
  }

  def testAgain: Result = {
    val other   = at("/b.txt")
    val content = FileContent.ofText("1\n2").asRight
    val model   = after(Files.initial, Msg.Add(List(korean, other)), Msg.Read(korean, content), Msg.Add(List(korean)))
    val browser = after(Files.initial, Msg.Add(List(inBrowser(1L, "a"))), Msg.Add(List(inBrowser(2L, "a"))))
    Result.all(
      List(
        model.entries ==== List(Entry(other, Content.Reading), Entry(korean, Content.Reading)),
        browser.entries ==== List(Entry(inBrowser(2L, "a"), Content.Reading)),
        // The answer for the first selection comes too late.
        after(browser, Msg.Read(inBrowser(1L, "a"), content)) ==== browser,
      )
    )
  }

  def testText: Result = {
    val entries =
      List(
        Entry(korean, Content.Lines(1)),
        Entry(at("/b"), Content.Lines(0)),
        Entry(inBrowser(1L, "c"), Content.Failed("a folder")),
        Entry(at("/d"), Content.Reading),
      )
    Files.textOf(Files.initial.copy(title = "목록", entries = entries)) ====
      "목록\n한글 파일.txt: 1 line\nb: 0 lines\nc: a folder\nd: reading\n"
  }

}
