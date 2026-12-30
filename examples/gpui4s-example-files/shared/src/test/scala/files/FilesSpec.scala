package files

import cats.Id
import cats.syntax.all.*
import files.Files.{Dialog, Entry, Model, Msg}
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
    example("a cancel and each error of a dialog change only the status", testNoPath),
    example("a file that comes again replaces its first entry", testAgain),
    example("the saved text has the title and the files", testText),
  )

  private val korean: FilePath = FilePath("/tmp/새 폴더/한글 파일.txt")

  private val update: (Msg, Model) => (Model, Cmd[Id, Msg]) =
    Files.update[Id](paths => paths.map(Entry(_, 1.asRight)), (_, _) => ())

  private def after(model: Model, msgs: Msg*): Model =
    msgs.foldLeft(model)((model, msg) => update(msg, model)._1)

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
    val (open, first)   = update(Msg.Open, Files.initial)
    val (again, second) = update(Msg.SaveAs, open)
    Result.all(
      List(
        open.dialog ==== Dialog.Open,
        Result.assert(first.actions.length === 1L).log("no dialog opens"),
        again ==== open,
        Result.assert(second.actions.isEmpty).log("a second dialog opens"),
      )
    )
  }

  def testNoPath: Result = {
    val open = after(Files.initial, Msg.Open)
    Result.all(
      List[(Msg, String)](
        Msg.Opened(None.asRight)                                 -> "Open: cancelled",
        Msg.Opened(FileDialogError.Unavailable.asLeft)           -> "Open: this platform has no file dialogs",
        Msg.Opened(FileDialogError.NotUnicode("/\ufffd").asLeft) -> "Open: the path is not valid Unicode: /\ufffd",
        Msg.SaveTo(None.asRight)                                 -> "Save: cancelled",
        Msg.SaveTo(FileDialogError.Failed("no disk").asLeft)     -> "Save: no disk",
      ).map { case (msg, status) => after(open, msg) ==== Files.initial.copy(status = status) }
    )
  }

  def testAgain: Result = {
    val other = Entry(FilePath("/b.txt"), 2.asRight)
    val model =
      after(Files.initial, Msg.Read(List(Entry(korean, 1.asRight), other)), Msg.Read(List(Entry(korean, 5.asRight))))
    Result.all(
      List(model.entries ==== List(other, Entry(korean, 5.asRight)), model.status ==== "Files: 2")
    )
  }

  def testText: Result = {
    val entries =
      List(Entry(korean, 1.asRight), Entry(FilePath("/b"), 0.asRight), Entry(FilePath("/c"), "a folder".asLeft))
    Files.textOf(Files.initial.copy(title = "목록", entries = entries)) ====
      "목록\n한글 파일.txt: 1 line\nb: 0 lines\nc: a folder\n"
  }

}
