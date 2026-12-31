package gpui4s.web.test

import cats.Id
import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

/** An app that opens, reads and saves files. Keys start each use, and the page gets each result. At the start, it opens a
  * dialog with no click of a person.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object FileTestApp extends Gpui4sApp[Id, List[PickedFile], FileTestApp.Msg] {

  enum Msg {
    case Open
    case OpenTwice
    case Opened(result: Either[FileDialogError, Option[List[PickedFile]]])
    case Dropped(files: List[PickedFile])
    case ReadAll
    case ReadLittle
    case ReadEnd
    case Read(file: PickedFile, result: Either[FileReadError, FileContent])
    case Save
    case Saved(result: Either[FileSaveError, SaveResult])
    case Click
  }

  private val keys: List[(String, Msg)] = List(
    "e" -> Msg.Open,
    "d" -> Msg.OpenTwice,
    "r" -> Msg.ReadAll,
    "l" -> Msg.ReadLittle,
    "b" -> Msg.ReadEnd,
    "s" -> Msg.Save,
    "k" -> Msg.Click,
  )

  override def window: WindowOptions = WindowOptions.titled("File test")

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  override def keyBindings(model: List[PickedFile]): List[KeyBinding] =
    keys.map { case (key, _) => KeyBinding(Shortcut.secondary(KeyName(key)), Action(key)) }

  override def program: Program[Id, List[PickedFile], Msg] =
    Program(init = (List.empty, open), update = update, view = _ => view, subscriptions = _ => Sub.none)

  private val open: Cmd[Id, Msg] = Cmd.openFiles(OpenOptions.many)(Msg.Opened(_))

  private def lineOf(file: PickedFile): String = s"${file.name}|${file.size.value.show}|${file.kind.show}"

  private def pick(event: String, files: List[PickedFile]): (List[PickedFile], Cmd[Id, Msg]) = {
    TestPage.addEvent(s"$event ${files.map(lineOf).mkString(" ")}")
    (files, Cmd.none)
  }

  private def readEach(files: List[PickedFile])(
    read: PickedFile => (Either[FileReadError, FileContent] => Msg) => Cmd[Id, Msg]
  ): (List[PickedFile], Cmd[Id, Msg]) =
    (files, files.map(file => read(file)(Msg.Read(file, _))).combineAll)

  private def update(msg: Msg, model: List[PickedFile]): (List[PickedFile], Cmd[Id, Msg]) = msg match {
    case Msg.Open => (model, open)
    case Msg.OpenTwice => (model, open |+| open)
    case Msg.Opened(Right(Some(files))) => pick("opened", files)
    case Msg.Opened(Right(None)) => log(model, "cancelled")
    case Msg.Opened(Left(error)) => log(model, s"open ${error.show}")
    case Msg.Dropped(files) => pick("dropped", files)
    case Msg.ReadAll => readEach(model)(file => Cmd.readFile(file)(_))
    case Msg.ReadLittle => readEach(model)(file => Cmd.readFileUpTo(file, ByteCount(10L))(_))
    case Msg.ReadEnd =>
      readEach(model) { file =>
        Cmd.readFilePart(file, ByteCount.unsafeFrom((file.size.value - 4L).max(0L)), 1.mb)(_)
      }
    case Msg.Read(file, Right(content)) => log(model, s"read ${file.name}: ${content.text}")
    case Msg.Read(file, Left(FileReadError.NotReadable(reason))) => log(model, s"unreadable ${file.name}: $reason")
    case Msg.Read(file, Left(error)) => log(model, s"error ${file.name}: ${error.show}")
    case Msg.Save =>
      (model, Cmd.saveFile(SaveOptions.named("한글 목록 1.txt"), FileContent.ofText("하나\n둘"))(Msg.Saved(_)))
    case Msg.Saved(result) => log(model, s"saved ${result.fold(_.show, _.show)}")
    case Msg.Click => log(model, "click")
  }

  private def log(model: List[PickedFile], line: String): (List[PickedFile], Cmd[Id, Msg]) = {
    TestPage.addEvent(line)
    (model, Cmd.none)
  }

  private def view: Element[Msg] = {
    val root = keys.foldLeft[Element.Div[Msg]](div.size(Fraction(1f)).bg(Color.rgb(0xffffff)).p(20.px)) {
      case (element, (key, msg)) => element.onAction(Action(key), msg)
    }
    root(
      text("File test"),
      div
        .w(200.px)
        .h(200.px)
        .bg(Color.rgb(0x2e7d32))
        .onDrop(DragType.files)(Msg.Dropped(_))
        .dragOver(Style.empty.bg(Color.rgb(0xd50000))),
    )
  }

}
