package gpui4s.headless

import cats.syntax.all.*
import files.FilesApp
import hedgehog.*
import hedgehog.runner.*

import java.nio.charset.StandardCharsets
import java.nio.file.{Files as Disk, Path}

/** Runs the example end to end with the Rust shim, in a GPUI test window that needs no display. It uses real files in a
  * new temporary folder.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object FilesAppSpec extends Properties {

  override def tests: List[Test] = List(
    example("File > Open reads files with Korean names and spaces, and the window reacts in the meantime", testOpen),
    example("dropped files and a dropped folder arrive", testDrop),
    example("File > Save As writes the list, and the dialog closes for the next one", testSave),
    example("the items are gray while they can do nothing", testGray),
    example("a key of the menu during unfinished Korean text changes no text and opens no dialog", testMarked),
  )

  /** A new folder with 2 files. The test deletes only what it made. */
  private def withFiles(test: (HeadlessApp, Path, Path, Path) => Result): Result = {
    val folder  = Disk.createTempDirectory("gpui4s 한글 폴더")
    val korean  = folder.resolve("한글 파일.txt")
    val english = folder.resolve("two words.txt")
    val saved   = folder.resolve("목록.txt")
    val _       = Disk.write(korean, "하나\n둘\n셋".getBytes(StandardCharsets.UTF_8))
    val _       = Disk.write(english, "one\n".getBytes(StandardCharsets.UTF_8))
    try HeadlessApp.run(FilesApp)(test(_, folder, korean, english))
    finally List(korean, english, saved, folder).foreach(path => Disk.deleteIfExists(path))
  }

  private def texts(title: String, status: String, clicks: Int, entries: String*): List[String] =
    List(title, "Open", "Save As", s"Clicks: ${clicks.show}", status, "Drop text files here") ::: entries.toList

  private val placeholder: String = "Name of the list"

  def testOpen: Result = withFiles { (app, _, korean, english) =>
    val opened  = app.clickMenu("File > Open...")
    val dialog  = app.dialog
    val clicked = app.click("Clicks: 0")
    val working = app.drawnTexts
    val answer  = app.answerDialog(List(korean, english).map(_.toString))
    val read    = app.awaitTexts(texts(placeholder, "Files: 2", 1, "한글 파일.txt: 3 lines", "two words.txt: 1 line"))
    Result.all(
      List(
        List(opened, clicked, answer).sequence_ ==== Right(()),
        dialog ==== Some(HeadlessApp.Dialog.Open),
        working ==== texts(placeholder, "No files yet", 1),
        Result.assert(read).log(app.drawnTexts.show),
      )
    )
  }

  def testDrop: Result = withFiles { (app, folder, korean, _) =>
    val dropped    = app
      .bounds("Drop text files here")
      .traverse_(place => app.dropFiles(List(korean.toString, folder.toString), place.x + 20f, place.y + 60f))
    val folderName = folder.getFileName.toString
    val read       = app.awaitTexts(texts(placeholder, "Files: 2", 0, "한글 파일.txt: 3 lines", s"$folderName: a folder"))
    Result.all(List(dropped ==== Right(()), Result.assert(read).log(app.drawnTexts.show)))
  }

  def testSave: Result = withFiles { (app, folder, korean, _) =>
    val opened    = app.key("cmd-o").flatMap(_ => app.answerDialog(List(korean.toString)))
    val read      = app.awaitTexts(texts(placeholder, "Files: 1", 0, "한글 파일.txt: 3 lines"))
    val typed     = app.key("tab").flatMap(_ => app.compose("목록")).flatMap(_ => app.commit("목록"))
    val asked     = app.key("cmd-s")
    val dialog    = app.dialog
    val target    = folder.resolve("목록.txt")
    val answer    = app.answerDialog(List(target.toString))
    val saved     = app.awaitTexts(texts("목록", "Saved: 목록.txt", 0, "한글 파일.txt: 3 lines"))
    val content   =
      Either.catchNonFatal(new String(Disk.readAllBytes(target), StandardCharsets.UTF_8)).leftMap(_.getMessage)
    val cancelled = app.key("cmd-s").flatMap(_ => app.answerDialog(List.empty))
    val after     = app.awaitTexts(texts("목록", "Save: cancelled", 0, "한글 파일.txt: 3 lines"))
    Result.all(
      List(
        List(opened, typed, asked, answer, cancelled).sequence_ ==== Right(()),
        (read, saved, after) ==== ((true, true, true)),
        dialog ==== Some(HeadlessApp.Dialog.Save),
        content ==== Right("목록\n한글 파일.txt: 3 lines\n"),
      )
    )
  }

  def testGray: Result = withFiles { (app, _, _, _) =>
    def file: List[String] = app.menuLines.filter(_.startsWith("File"))
    val before             = file
    val opened             = app.clickMenu("File > Open...")
    val during             = file
    val closed             = app.answerDialog(List.empty)
    Result.all(
      List(
        List(opened, closed).sequence_ ==== Right(()),
        before ==== List("File > Open... [cmd-o]", "File > Save As... [cmd-s]", "File > Clear the List (gray)"),
        Result.assert(during.length === 3 && during.forall(_.endsWith("(gray)"))).log(during.show),
        file ==== before,
      )
    )
  }

  def testMarked: Result = withFiles { (app, _, _, _) =>
    val composed = app.key("tab").flatMap(_ => app.compose("한"))
    val taken    = app.keyWithMenus("cmd-o")
    val during   = (app.dialog, app.field(placeholder).map(_.marked))
    val done     = app.commit("한").flatMap(_ => app.key("cmd-o"))
    Result.all(
      List(
        List(composed, done).sequence_ ==== Right(()),
        taken ==== true,
        during ==== ((None, Some("한"))),
        app.dialog ==== Some(HeadlessApp.Dialog.Open),
        app.answerDialog(List.empty) ==== Right(()),
      )
    )
  }

}
