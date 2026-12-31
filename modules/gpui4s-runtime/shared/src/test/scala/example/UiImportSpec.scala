package example

import cats.Id
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

/** Uses each name of `gpui4s.ui` as an app does, with one import of gpui4s.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object UiImportSpec extends Properties {

  override def tests: List[Test] = List(
    example("one import is enough for an app", testApp),
    example("a titled window has 900 x 750 pixels", testTitled),
    example("a command and the text of the close question need no other import", testClose),
    example("the import does not bring the packages of gpui4s", testPackages),
    example("a helper with the type Element.Div has the methods of a div", testDivType),
    example("a helper with the type Element.Img has the methods of an image", testImgType),
    example("a helper with the type Element.TextField has the methods of a text field", testTextFieldType),
    example("a helper with the type Element.VirtualList has the methods of a list", testVirtualListType),
    example("a helper with the type Element.Svg has the methods of an svg", testSvgType),
  )

  private object App extends AppEntry[Id, Int, Int] {
    override def window: WindowOptions          = WindowOptions.titled("app")
    override def closeQuestion: CloseQuestion   = CloseQuestion.default.copy(message = "Saving")
    override def program: Program[Id, Int, Int] =
      Program(
        init = (0, Cmd.none),
        update = (msg, model) => (msg + model, Cmd.none),
        view = view,
        subscriptions = _ => Sub.none,
      )

    private val Save: Action = Action("save")

    override def keyBindings(model: Int): List[KeyBinding] =
      List(
        KeyBinding(Shortcut.secondary(KeyName("s")), Save),
        KeyBinding(Shortcut(KeyName("s"), Set(ShortcutKey.Control, ShortcutKey.Alt)), Save),
        KeyBinding(Shortcut.key(KeyName.Enter).shift, Action(model.toString)),
      )

    override def menus(model: Int): List[Menu] = List(
      Menu.app,
      Menu("File")(
        MenuItem("Save", Save).marked(MenuMark.Checked),
        MenuItem.separator,
        MenuItem.submenu("More")(MenuItem("Save again", Save)),
      ),
      Menu("편집")(MenuItem.Standard("복사", MenuCommand.Copy)),
    )

    private def countOf(result: Either[FileDialogError, Option[List[PickedFile]]]): Int = result match {
      case Right(files) =>
        files.fold(0)(
          _.map(file =>
            file.kind match {
              case FileKind.File => file.name.length
              case FileKind.Folder => 0
            }
          ).sum
        )
      case Left(FileDialogError.Unavailable | FileDialogError.NotAllowed) => -1
      case Left(FileDialogError.NotUnicode(_) | FileDialogError.Failed(_)) => -2
    }

    def dialogs: Cmd[Id, Int] = Cmd(
      Cmd.openFiles[Id, Int](OpenOptions.many.button("Import"))(countOf).actions ++
        Cmd.openFolders[Id, Int](OpenOptions.one)((_: Either[FileDialogError, Option[List[FilePath]]]) => 1).actions ++
        Cmd.saveFile[Id, Int](SaveOptions.named("a.txt").in(FilePath("/tmp")), FileContent.ofText("a"))(savedOf).actions
    )

    private def savedOf(result: Either[FileSaveError, SaveResult]): Int = result match {
      case Right(SaveResult.Saved(_) | SaveResult.Downloading(_)) => 1
      case Right(SaveResult.Cancelled) => 0
      case Left(FileSaveError.NoPlace(_) | FileSaveError.NotWritten(_, _)) => -1
    }

    def reads(file: PickedFile, limit: ByteCount): Cmd[Id, Int] = Cmd(
      Cmd.readFile[Id, Int](file)(lengthOf).actions ++
        Cmd.readFileUpTo[Id, Int](file, limit)(lengthOf).actions ++
        Cmd.readFilePart[Id, Int](file, 1.mb, 2.mb)(lengthOf).actions
    )

    private def lengthOf(result: Either[FileReadError, FileContent]): Int = result.fold(_ => -1, _.length)

    private def outside: Element[Int] = div.onDrop(DragType.files)(files => files.length)

    private def mouse(model: Int): Element[Int] =
      div
        .overflowScroll
        .cursor(CursorStyle.PointingHand)
        .opacity(Opacity(0.5f))
        .hover(Style.empty.cursorPointer)
        .active(Style.empty.opacity(Opacity(1f)))
        .onMouseDown(MouseButton.Left, model)
        .onMouseDownWith((down: MouseDownEvent) => Some(down.count.value))
        .onMouseUpWith((up: MouseUpEvent) => Some(up.count.value))
        .onMouseMove((move: MouseMoveEvent) => move.modifiers.size)
        .onHover {
          case HoverEvent.Entered => 1
          case HoverEvent.Left => 0
        }
        .onScroll { (scroll: ScrollEvent) =>
          scroll.delta match {
            case ScrollDelta.InPixels(_, _) => 1
            case ScrollDelta.InLines(_, _) => 2
          }
        }

    private val field: FocusHandle = FocusHandle(Key("field"))

    def focusField: Cmd[Id, Int] = Cmd.focus(field)

    private def keyboard(model: Int): Element[Int] =
      div
        .trackFocus(field)
        .tabIndex(0)
        .focus(Style.empty.opacity(Opacity(1f)))
        .focusVisible(Style.empty.opacity(Opacity(0.9f)))
        .inFocus(Style.empty.opacity(Opacity(0.8f)))
        .onFocus(1)
        .onBlur(0)
        .onKeyDownWith { (down: KeyDownEvent) =>
          (down.keystroke, down.press) match {
            case (Keystroke(KeyName.Up, _, modifiers), KeyPress.New) if modifiers.contains(ModifierKey.Alt) => Some(1)
            case (_, KeyPress.New | KeyPress.Held) => None
          }
        }
        .onKeyUpWith((up: KeyUpEvent) => up.keystroke.char.map(_.length))
        .onKeyUp(KeyName.Enter, model)
        .onAction(Save, 1)

    private val place: Placement = Placement.below.end.gap(2.px)

    private def popups(model: Int): Element[Int] =
      button("More").onClick(1)(
        tooltip.p(4.px)(text("More")),
        popup(place).onDismiss(0)(text("Hello")),
        menu(Placement.at(Position(1.px, 2.px))).onDismiss(0)(menuItem("Rename").onClick(model)),
      )

    private val time: Millis = 200.ms

    private def moving(model: Int): Element[Int] =
      button("Move")
        .w(model.px)
        .transition(time, Easing.EaseOut)
        .animateRepeated(Style.empty.opacity(Opacity(0f)), Style.empty, time, Easing.Linear, Repeat.Loop)

    private val CardDrag: DragType[Int] = DragType("card")

    private def dragging(model: Int): Element[Int] =
      div(
        button("Card").draggable(CardDrag, model),
        div
          .onDropWith(CardDrag) { (card, event: DropEvent) =>
            val target: Bounds = event.target
            Option.when(target.width.value > 0f)(card)
          }
          .dragOver(Style.empty.bg(Color.rgb(0x90caf9))),
      )

    private def chart(model: Int): Element[Int] =
      canvas { (size: CanvasSize) =>
        val red = Color.rgb(0xff0000)
        val arc = Path.from(0f, 0f).arcTo(9f, 9f, 9f, ArcSize.Small, ArcDirection.Clockwise)
        List(
          Paint.rect(0f, 0f, size.width, model.toFloat).bg(red),
          Paint.stroke(arc, 1f, red),
          Paint.text("a", 1f, 1f).center.textSize(12.px),
        )
      }.h(20.px).onClick(1)

    private val icon: ImageBytes = ImageBytes.ofText("<svg/>")

    private def images: Element[Int] =
      div(
        img(ImageSource.bytes(ImageFormat.Png, ImageBytes(Array.empty[Byte]))).objectFit(ObjectFit.Cover).grayscale,
        img(ImageSource.uri("https://example.com/a.png")).w(20.px).onClick(1),
        svg(icon).size(16.px).textColor(Color.rgb(0x2e7d32)).hover(Style.empty.opacity(Opacity(0.5f))),
      )

    def paste: Cmd[Id, Int] = Cmd.readClipboard {
      case Right(text) => text.fold(0)(_.length)
      case Left(ClipboardError.Unavailable | ClipboardError.Denied(_)) => -1
    }

    def copy: Cmd[Id, Int] = Cmd.writeClipboard("copied")

    private def view(model: Int): Element[Int] = {
      val style: Style   = Style.empty.bg(Color.rgb(0x2e7d32)).p(1.rems)
      val width: Pixels  = 100.px
      val gap: Rems      = 2.rems
      val part: Fraction = Fraction(0.5f)
      div
        .withStyle(style)
        .flex
        .gap(gap)
        .w(width)
        .h(part)
        .px(8.px)(
          text(model.toString),
          button("+").onClickWith((_: ClickEvent) => Some(1)),
          memo(model)(count => text(count.toString)).key(Key("count")),
          mouse(model),
          keyboard(model),
          images,
          popups(model),
          moving(model),
          chart(model),
          dragging(model),
          outside,
          textField("").placeholder("Name").onTextChanged(_.length),
          virtualList(Vector(1, 2, 3), 20.px)(identity)(n => button(n.toString).onClick(n)).h(100.px).onFocus(1),
        )
    }
  }

  def testApp: Result = {
    val (model, _) = App.program.init
    App.program.view(model) match {
      case Element.Div(_, _, _, children) => children.length ==== 13
      case Element.Text(_) | Element.Mapped(_, _) | Element.Keyed(_, _) | Element.Memo(_, _, _, _) |
           Element.Img(_, _, _, _, _) | Element.Svg(_, _, _, _) | Element.TextField(_, _, _, _, _) |
           Element.VirtualList(_, _, _, _, _) | Element.Canvas(_, _, _, _) =>
        Result.failure
    }
  }

  def testTitled: Result = App.window ==== WindowOptions("app", 900.px, 750.px)

  def testClose: Result = {
    val save = Cmd.attempt[Id, Int, Int](1)(_.getOrElse(0)).askBeforeClose
    Result.all(
      List(
        save.actions.length ==== 1L,
        Cmd.quitNow[Id, Int].actions.length ==== 1L,
        App.focusField.actions.length ==== 1L,
        (App.paste.actions.length, App.copy.actions.length) ==== ((1L, 1L)),
        App.closeQuestion.message ==== "Saving",
        App.dialogs.actions.length ==== 3L,
        App.menus(3).map(_.title) ==== List("App", "File", "편집"),
        App.keyBindings(3).map(_.action.value) ==== List("save", "save", "3"),
        App.closeQuestion.waitLabel ==== CloseQuestion.default.waitLabel,
      )
    )
  }

  def testPackages: Result =
    Result.assert(!scala.compiletime.testing.typeChecks("core.Display.Flex")).log("`core` is visible")

  private def box: Element.Div[Int] = div(text("a"))

  private def picture: Element.Img[Int] = img(ImageSource.uri("https://example.com/a.png"))

  private def input: Element.TextField[Int] = textField("a")

  private def shape: Element.Svg[Int] = svg(ImageBytes.ofText("<svg/>"))

  def testDivType: Result = {
    val changed: Element.Div[Int] = box.w(20.px).onFocus(1).tabIndex(0)(text("b"))
    val mapped: Element[String]   = box.map(_.toString)
    val keyed: Element[Int]       = box.key(Key("box"))
    Result.all(
      List(
        changed.handlers.focus ==== Some(1),
        changed.children ==== List(text("a"), text("b")),
        mapped match {
          case Element.Mapped(Element.Div(_, _, _, _), _) => Result.success
          case _ => Result.failure
        },
        keyed match {
          case Element.Keyed(key, Element.Div(_, _, _, _)) => key ==== Key("box")
          case _ => Result.failure
        },
      )
    )
  }

  def testImgType: Result = {
    val changed: Element.Img[Int] = picture.objectFit(ObjectFit.Cover).onBlur(2).w(20.px)
    Result.all(
      List(
        changed.imageStyle.objectFit ==== ObjectFit.Cover,
        changed.handlers.blur ==== Some(2),
      )
    )
  }

  def testTextFieldType: Result = {
    val changed: Element.TextField[Int] =
      input.placeholder("Name").w(20.px).onFocus(4).onTextChanged(_.length).onKeyDown(KeyName.Enter, 5)
    Result.all(
      List(
        (changed.content, changed.placeholderText) ==== (("a", "Name")),
        changed.handlers.focus ==== Some(4),
        changed.handlers.textChanged.map(_("abc")) ==== Some(Some(3)),
      )
    )
  }

  private def rows: Element.VirtualList[Int] =
    virtualList(Vector("a", "b"), 2.rems)(_.length)(name => text(name))

  def testVirtualListType: Result = {
    val changed: Element.VirtualList[Int] = rows.h(20.px).onFocus(3).tabIndex(0)
    Result.all(List(changed.handlers.focus ==== Some(3), changed.rows.count ==== 2))
  }

  def testSvgType: Result = {
    val changed: Element.Svg[Int] = shape.size(16.px).onFocus(3)
    changed.handlers.focus ==== Some(3)
  }

}
