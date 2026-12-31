package gpui4s.headless

import cats.syntax.all.*
import gpui4s.protocol.WindowId
import hedgehog.*
import hedgehog.runner.*
import notes.NotesApp

/** Runs the example end to end with the Rust shim, in GPUI test windows that need no display.
  *
  * @author Kevin Lee
  * @since 2027-01-01
  */
object NotesAppSpec extends Properties {

  override def tests: List[Test] = List(
    example("a note opens in its own window with the focus in its text, and both windows show each change", testOpen),
    example("each note window closes alone, and one with an unsaved text asks first", testClose),
    example("the menu items and the keys are for the active window", testMenus),
    example("Korean text in 2 windows does not mix", testKorean),
  )

  private val main: WindowId   = WindowId(1L)
  private val first: WindowId  = WindowId(2L)
  private val second: WindowId = WindowId(3L)

  private def list(status: String, notes: String*): List[String] =
    status :: "New" :: notes.toList.zipWithIndex.flatMap {
      case (note, index) => List(note, s"Open ${(index + 1).show}")
    }

  private def in[A](app: HeadlessApp, window: WindowId)(act: => A): A = {
    val _ = app.select(window)
    act
  }

  def testOpen: Result = HeadlessApp.run(NotesApp) { app =>
    val opened = app.click("Open 1")
    val listed = app.drawnTexts
    val typed  = in(app, first)(app.typeText("!"))
    val title  = app.title
    val state  = app.drawnTexts
    val saved  = app.click("Save")
    val ticked = app.key("cmd-d")
    Result.all(
      List(
        List(opened, typed, saved, ticked).sequence_ ==== Right(()),
        app.windowCount ==== 2,
        listed ==== list("Notes: 3, open: 1", "[ ] Buy milk", "[ ] 한글 메모", "[x] Call Mina"),
        title ==== "Buy milk!",
        state ==== List("[ ] Not saved", "Buy milk!", "Save", "More"),
        app.drawnTexts ==== List("[x] Saved", "Buy milk!", "Save", "More"),
        in(app, main)(app.drawnTexts) ==== list(
          "Notes: 3, open: 1",
          "[x] Buy milk!",
          "[ ] 한글 메모",
          "[x] Call Mina",
        ),
        Result.assert(app.treesAgree).log("the trees differ"),
      )
    )
  }

  def testClose: Result = HeadlessApp.run(NotesApp) { app =>
    val opened  = app.click("Open 1").flatMap(_ => app.click("Open 3"))
    val typed   = in(app, first)(app.typeText("x"))
    // The app decides, so the window is open directly after the click.
    val refused = app.closeWindow()
    val asked   = app.drawnTexts
    val closed  = in(app, second)(app.closeWindow())
    val left    = app.windowCount
    val discard = in(app, first)(app.click("Discard"))
    val end     = app.windowCount
    val status  = in(app, main)(app.drawnTexts.headOption)
    Result.all(
      List(
        List(opened, typed, discard).sequence_ ==== Right(()),
        Result.assert(refused.isLeft && closed.isLeft),
        asked ==== List("[ ] Not saved", "Buy milkx", "Save the text?", "Save it", "Discard", "Continue"),
        (left, end, status) ==== ((2, 1, Some("Notes: 3, open: 0"))),
        app.hasEnded ==== false,
        app.closeWindow() ==== Right(()),
        app.hasEnded ==== true,
      )
    )
  }

  def testMenus: Result = HeadlessApp.run(NotesApp) { app =>
    def note: List[String] = app.menuLines.filter(_.startsWith("Note"))
    val inList             = note
    val opened             = app.click("Open 1").flatMap(_ => app.click("Open 2"))
    val inNote             = in(app, second)(note)
    val done               = app.clickMenu("Note > Done or Not Done")
    val texts              = (app.drawnTexts.headOption, in(app, first)(app.drawnTexts.headOption))
    val again              = in(app, main)(note)
    Result.all(
      List(
        List(opened, done).sequence_ ==== Right(()),
        inList ==== List(
          "Note > New [cmd-n]",
          "Note > Save [cmd-s] (gray)",
          "Note > Done or Not Done [cmd-d] (gray)",
          "Note > Show the List [cmd-l] (gray)",
        ),
        inNote ==== inList.map(_.stripSuffix(" (gray)")),
        texts ==== ((Some("[x] Saved"), Some("[ ] Saved"))),
        again ==== inList,
      )
    )
  }

  def testKorean: Result = HeadlessApp.run(NotesApp) { app =>
    val opened = app.click("New").flatMap(_ => app.click("New"))
    val marked = in(app, first)(app.compose("하"))
    val other  = in(app, second)(app.compose("글").flatMap(_ => app.commit("글")))
    val title  = app.title
    val done   = in(app, first)(app.commit("한"))
    Result.all(
      List(
        List(opened, marked, other, done).sequence_ ==== Right(()),
        (title, app.title) ==== (("글", "한")),
        in(app, main)(app.drawnTexts.headOption) ==== Some("Notes: 5, open: 2"),
      )
    )
  }

}
