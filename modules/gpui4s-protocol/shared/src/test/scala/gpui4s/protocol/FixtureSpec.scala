package gpui4s.protocol

import cats.syntax.show.*
import gpui4s.core.*
import hedgehog.*
import hedgehog.runner.*

/** Compares the Scala codecs with the files in `protocol-fixtures/`.
  *
  * The Rust tests in `rust/gpui4s-shim-core/src/protocol/fixture_tests.rs` compare the Rust codecs with the same files,
  * and they write the files. Each side has its own list of the expected values. So when one codec or one list changes
  * and the other does not, a test fails.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object FixtureSpec extends Properties {

  override def tests: List[Test] = List(
    example("each file has a case, and each case has a file", testFileNames),
    example("the files of the commands have each kind of command", testAllCommands),
    example("the files of the events have each kind of event", testAllEvents),
    example("the files of the commands have each style property", testAllStyleProperties),
  ) ++
    commandCases.map {
      case (name, commands) =>
        example(s"commands/$name", agree(s"commands/$name", commands, CommandCodec.encode, CommandCodec.decode))
    } ++
    eventCases.map {
      case (name, events) =>
        example(s"events/$name", agree(s"events/$name", events, EventCodec.encode, EventCodec.decode))
    } ++
    brokenCommandCases.map {
      case (name, error) =>
        example(s"broken-commands/$name", broken(s"broken-commands/$name", error, CommandCodec.decode))
    } ++
    brokenEventCases.map {
      case (name, error) => example(s"broken-events/$name", broken(s"broken-events/$name", error, EventCodec.decode))
    } ++
    List(
      example("unknown-messages/commands", testUnknownCommands),
      example("unknown-messages/events", testUnknownEvents),
    )

  private def withFile(name: String)(check: Array[Byte] => Result): Result =
    FixtureFiles.all.get(s"$name.hex") match {
      case Some(content) =>
        check(content.split("\\s+").filter(_.nonEmpty).map(byte => Integer.parseInt(byte, 16).toByte))
      case None => Result.failure.log(s"There is no file $name.hex")
    }

  private def hex(bytes: Array[Byte]): String = bytes.map(byte => f"${byte & 0xff}%02x").mkString(" ")

  private def agree[A](
    name: String,
    messages: List[A],
    encode: List[A] => Array[Byte],
    decode: Array[Byte] => Either[ProtocolError, Batch[A]],
  ): Result = withFile(name) { bytes =>
    Result.all(
      List(
        hex(encode(messages)) ==== hex(bytes),
        decode(bytes) ==== Right(Batch(messages, List.empty)),
      )
    )
  }

  private def broken[A](
    name: String,
    error: ProtocolError,
    decode: Array[Byte] => Either[ProtocolError, Batch[A]],
  ): Result = withFile(name)(bytes => decode(bytes) ==== Left(error))

  private def node(id: Long): NodeId                       = NodeId(id)
  private def window(id: Long): WindowId                   = WindowId(id)
  private def index(value: Int): ChildIndex                = ChildIndex.unsafeFrom(value)
  private def px(value: Float): AbsoluteLength             = AbsoluteLength.InPixels(Pixels.unsafeFrom(value))
  private def rem(value: Float): AbsoluteLength            = AbsoluteLength.InRems(Rems.unsafeFrom(value))
  private def defPx(value: Float): DefiniteLength          = DefiniteLength.Absolute(px(value))
  private def defRem(value: Float): DefiniteLength         = DefiniteLength.Absolute(rem(value))
  private def relative(value: Float): DefiniteLength       = DefiniteLength.Relative(Fraction.unsafeFrom(value))
  private def length(definite: DefiniteLength): Length     = Length.Definite(definite)
  private def factor(value: Float): FlexFactor             = FlexFactor.unsafeFrom(value)
  private def color(r: Int, g: Int, b: Int, a: Int): Color =
    Color(
      ColorChannel.unsafeFrom(r),
      ColorChannel.unsafeFrom(g),
      ColorChannel.unsafeFrom(b),
      ColorChannel.unsafeFrom(a),
    )

  private def setStyle(properties: StyleProperty*): List[Command] =
    List(Command.SetStyle(node(1), StyleState.Base, properties.toList))

  private lazy val commandCases: List[(String, List[Command])] = List(
    "empty-batch"               -> List.empty,
    "create-node"               -> List(
      Command.CreateNode(node(1), NodeKind.Div),
      Command.CreateNode(node(2), NodeKind.Text),
      Command.CreateNode(node(3), NodeKind.Img),
      Command.CreateNode(node(4), NodeKind.Svg),
      Command.CreateNode(node(5), NodeKind.TextField),
      Command.CreateNode(node(6), NodeKind.VirtualList),
      Command.CreateNode(node(7), NodeKind.Canvas),
    ),
    "remove-node"               -> List(Command.RemoveNode(node(3))),
    "insert-child"              -> List(Command.InsertChild(node(1), index(5), node(2))),
    "move-child"                -> List(Command.MoveChild(node(1), index(2), index(0))),
    "remove-child"              -> List(Command.RemoveChild(node(1), node(2))),
    "set-text"                  -> List(
      Command.SetText(node(2), "Hello, gpui4s"),
      Command.SetText(node(2), ""),
      Command.SetText(node(2), "é 한글 😀 \u0000 end"),
    ),
    "set-style-empty"           -> setStyle(),
    "set-style-layout"          -> setStyle(
      StyleProperty.Display(Display.Block),
      StyleProperty.Display(Display.Flex),
      StyleProperty.Display(Display.None),
      StyleProperty.FlexDirection(FlexDirection.Row),
      StyleProperty.FlexDirection(FlexDirection.Column),
      StyleProperty.FlexDirection(FlexDirection.RowReverse),
      StyleProperty.FlexDirection(FlexDirection.ColumnReverse),
      StyleProperty.FlexWrap(FlexWrap.NoWrap),
      StyleProperty.FlexWrap(FlexWrap.Wrap),
      StyleProperty.FlexWrap(FlexWrap.WrapReverse),
      StyleProperty.FlexGrow(factor(1f)),
      StyleProperty.FlexShrink(factor(0.5f)),
      StyleProperty.FlexBasis(Length.Auto),
    ),
    "set-style-alignment"       -> setStyle(
      StyleProperty.AlignItems(AlignItems.Start),
      StyleProperty.AlignItems(AlignItems.End),
      StyleProperty.AlignItems(AlignItems.FlexStart),
      StyleProperty.AlignItems(AlignItems.FlexEnd),
      StyleProperty.AlignItems(AlignItems.Center),
      StyleProperty.AlignItems(AlignItems.Baseline),
      StyleProperty.AlignItems(AlignItems.Stretch),
      StyleProperty.AlignSelf(AlignItems.Center),
      StyleProperty.AlignContent(AlignContent.Start),
      StyleProperty.AlignContent(AlignContent.End),
      StyleProperty.AlignContent(AlignContent.FlexStart),
      StyleProperty.AlignContent(AlignContent.FlexEnd),
      StyleProperty.AlignContent(AlignContent.Center),
      StyleProperty.AlignContent(AlignContent.Stretch),
      StyleProperty.AlignContent(AlignContent.SpaceBetween),
      StyleProperty.AlignContent(AlignContent.SpaceEvenly),
      StyleProperty.AlignContent(AlignContent.SpaceAround),
      StyleProperty.JustifyContent(AlignContent.SpaceBetween),
    ),
    "set-style-size"            -> setStyle(
      StyleProperty.Width(length(defPx(100.5f))),
      StyleProperty.Height(length(defRem(2f))),
      StyleProperty.MinWidth(length(relative(0.5f))),
      StyleProperty.MinHeight(Length.Auto),
      StyleProperty.MaxWidth(length(defPx(640f))),
      StyleProperty.MaxHeight(length(relative(1f))),
    ),
    "set-style-spacing"         -> setStyle(
      StyleProperty.PaddingTop(defPx(1f)),
      StyleProperty.PaddingRight(defRem(2f)),
      StyleProperty.PaddingBottom(relative(0.25f)),
      StyleProperty.PaddingLeft(defPx(4f)),
      StyleProperty.MarginTop(length(defPx(-5f))),
      StyleProperty.MarginRight(Length.Auto),
      StyleProperty.MarginBottom(length(defRem(7f))),
      StyleProperty.MarginLeft(length(relative(0.125f))),
      StyleProperty.ColumnGap(defPx(9f)),
      StyleProperty.RowGap(defPx(10f)),
    ),
    "set-style-borders"         -> setStyle(
      StyleProperty.BorderTopWidth(px(1f)),
      StyleProperty.BorderRightWidth(px(2f)),
      StyleProperty.BorderBottomWidth(px(3f)),
      StyleProperty.BorderLeftWidth(rem(0.25f)),
      StyleProperty.TopLeftRadius(px(5f)),
      StyleProperty.TopRightRadius(px(6f)),
      StyleProperty.BottomRightRadius(px(7f)),
      StyleProperty.BottomLeftRadius(rem(0.5f)),
    ),
    "set-style-colors-and-text" -> setStyle(
      StyleProperty.Background(color(0x25, 0x63, 0xeb, 0xff)),
      StyleProperty.BorderColor(color(0, 1, 2, 3)),
      StyleProperty.TextColor(color(255, 254, 253, 0)),
      StyleProperty.TextSize(rem(1.5f)),
    ),
    "set-style-effects"         -> setStyle(
      List(0f, 0.5f, 1f).map(value => StyleProperty.Opacity(Opacity.unsafeFrom(value))) :::
        CursorStyle.values.toList.map(StyleProperty.Cursor(_)) :::
        Overflow.values.toList.map(StyleProperty.OverflowX(_)) :::
        List(StyleProperty.OverflowY(Overflow.Scroll))*
    ),
    "set-style-states"          -> StyleState.values.toList.drop(1).flatMap { state =>
      List(
        Command.SetStyle(node(1), state, List(StyleProperty.Background(color(1, 2, 3, 4)))),
        Command.ClearStyle(node(1), state, List(StylePropertyName.Background)),
      )
    },
    "set-style-number-limits"   -> setStyle(
      StyleProperty.Width(length(defPx(-0f))),
      StyleProperty.Width(length(defPx(0.1f))),
      StyleProperty.Width(length(defPx(Float.MaxValue))),
      StyleProperty.Width(length(defPx(Float.MinValue))),
      StyleProperty.Width(length(defPx(Float.MinPositiveValue))),
      StyleProperty.FlexGrow(factor(Float.MaxValue)),
      StyleProperty.FlexGrow(factor(-0f)),
    ),
    "clear-style"               -> List(
      Command.ClearStyle(node(1), StyleState.Base, StylePropertyName.values.toList)
    ),
    "set-listeners"             ->
      (EventKind.values.toList.map(Set(_)) ::: List(EventKind.values.toSet, Set.empty[EventKind]))
        .map(Command.SetListeners(node(1), _)),
    "set-focusability"          -> List(
      Focusability.NotFocusable,
      Focusability.Focusable,
      Focusability.TabStop(0),
      Focusability.TabStop(-1),
      Focusability.TabStop(Int.MaxValue),
      Focusability.TabStop(Int.MinValue),
    ).map(Command.SetFocusability(node(1), _)),
    "focus-node"                -> List(Command.FocusNode(node(1))),
    "set-image"                 -> List(Command.SetImage(node(3), ImageId(9L))),
    "set-image-style"           -> (for {
      objectFit <- ObjectFit.values.toList
      colors    <- ImageColors.values.toList
    } yield Command.SetImageStyle(node(3), ImageStyle(objectFit, colors))),
    "add-image"                 -> (
      ImageFormat
        .values
        .toList
        .zipWithIndex
        .map {
          case (format, code) =>
            val bytes = Array[Byte](0, 0x7f, 0x80.toByte, 0xff.toByte, code.toByte)
            ImageSource.bytes(format, ImageBytes(bytes))
        } ::: List(
        ImageSource.bytes(ImageFormat.Png, ImageBytes(Array.empty[Byte])),
        ImageSource.uri("https://example.com/그림.png"),
        ImageSource.uri(""),
      )
    ).map(Command.AddImage(ImageId(9L), _)),
    "remove-image"              -> List(Command.RemoveImage(ImageId(-1L))),
    "set-field-text"            -> List(
      Command.SetFieldText(node(8), TextRevision(0L), TextUpdate.Correct, "한글 😀"),
      Command.SetFieldText(node(8), TextRevision(0L), TextUpdate.Replace, "한글 😀"),
      Command.SetFieldText(node(8), TextRevision(-1L), TextUpdate.Correct, ""),
    ),
    "set-placeholder"           -> List(Command.SetPlaceholder(node(8), "이름")),
    "set-rows"                  -> List(
      Command.SetRows(node(9), RowCount(100000), px(32f), List(0, 7, 99999).map(RowIndex.unsafeFrom)),
      Command.SetRows(node(9), RowCount(0), rem(1.5f), List.empty),
    ),
    "set-actions"               -> List(
      Command.SetActions(node(1), List(Action("save"), Action("검색"))),
      Command.SetActions(node(1), List.empty),
    ),
    "set-layer"                 -> List(
      Layer.Popup(Placement.Beside(Side.Below, Alignment.Start, Pixels(4.5f))),
      Layer.Popup(Placement.Beside(Side.Above, Alignment.Center, Pixels(4.5f))),
      Layer.Popup(Placement.Beside(Side.Right, Alignment.End, Pixels(4.5f))),
      Layer.Popup(Placement.Beside(Side.Left, Alignment.Start, Pixels(4.5f))),
      Layer.Menu(Placement.At(position(120f, -1f))),
      Layer.Tooltip,
      Layer.InLayout,
    ).map(Command.SetLayer(node(1), _)),
    "set-transition"            ->
      (Easing.values.toList.map(easing => Some(Transition(200.ms, easing))) ::: List(None))
        .map(Command.SetTransition(node(1), _)),
    "set-animation"             ->
      (Repeat
        .values
        .toList
        .map { repeat =>
          Some(
            AnimationProperties(
              List(StyleProperty.Opacity(Opacity(0f))),
              List(StyleProperty.Opacity(Opacity(1f)), StyleProperty.Width(Length.Auto)),
              Int.MaxValue.ms,
              Easing.EaseOut,
              repeat,
            )
          )
        } ::: List(None)).map(Command.SetAnimation(node(1), _)),
    "set-drag-drop"             -> List(
      Command.SetDragDrop(node(1), Some("card"), List("card", "파일")),
      Command.SetDragDrop(node(1), None, List.empty),
    ),
    "set-drawing"               -> List(
      Command.SetDrawing(node(7), drawing),
      Command.SetDrawing(node(7), List.empty),
    ),
    "set-key-bindings"          -> List(
      Command.SetKeyBindings(
        List(
          KeyBinding(Shortcut.secondary(KeyName("s")), Action("save")),
          KeyBinding(
            Shortcut(KeyName.Up, ShortcutKey.values.toSet - ShortcutKey.Secondary),
            Action("검색"),
          ),
        )
      ),
      Command.SetKeyBindings(List.empty),
    ),
    "set-menus"                 -> List(Command.SetMenus(menus), Command.SetMenus(List.empty)),
    "choose-paths"              -> List(
      Command.ChoosePaths(RequestId(1L), PathKind.Files, OpenOptions.many.button("가져오기")),
      Command.ChoosePaths(RequestId(-1L), PathKind.Folders, OpenOptions.one),
    ),
    "choose-save-path"          -> List(
      Command.ChooseSavePath(RequestId(2L), SaveOptions.named("한글 파일.txt").in(FilePath("/tmp/새 폴더"))),
      Command.ChooseSavePath(RequestId(3L), SaveOptions.default),
    ),
    "write-clipboard"           -> List(Command.WriteClipboard("é\n한글")),
    "read-clipboard"            -> List(Command.ReadClipboard(RequestId(-1L))),
    "open-window"               -> List(
      Command.OpenWindow(
        window(1),
        WindowRole.Main,
        WindowOptions("Counter 카운터", Pixels(480f), Pixels(320f)),
        node(7),
      )
    ),
    "open-extra-window"         -> List(
      Command.OpenWindow(
        window(2),
        WindowRole.Extra,
        WindowOptions("메모", Pixels(480f), Pixels(320f)).minSize(Pixels(200f), Pixels(100.5f)),
        node(8),
      )
    ),
    "bring-window-to-front"     -> List(Command.BringWindowToFront(window(2))),
    "close-window"              -> List(Command.CloseWindow(window(1))),
    "set-window-title"          -> List(Command.SetWindowTitle(window(1), "New title")),
    "quit"                      -> List(Command.Quit),
    "set-close-question"        -> List(
      Command.SetCloseQuestion(CloseQuestion("Work is still in progress", "저장 중", "Wait", "Quit Now")),
      Command.SetCloseQuestion(CloseQuestion("", "", "", "")),
    ),
    "clear-close-question"      -> List(Command.ClearCloseQuestion),
    "ask-before-quit"           -> List(Command.AskBeforeQuit),
    "id-and-index-limits"       -> List(
      Command.RemoveNode(node(0L)),
      Command.RemoveNode(node(-1L)),
      Command.RemoveNode(node(Long.MaxValue)),
      Command.RemoveNode(node(Long.MinValue)),
      Command.RemoveNode(node(0x0102030405060708L)),
      Command.MoveChild(node(1), index(0), index(Int.MaxValue)),
    ),
    "several-messages"          -> List(
      Command.CreateNode(node(1), NodeKind.Div),
      Command.SetStyle(node(1), StyleState.Base, List(StyleProperty.Display(Display.Flex))),
      Command.CreateNode(node(2), NodeKind.Text),
      Command.SetText(node(2), "0"),
      Command.InsertChild(node(1), index(0), node(2)),
      Command.Quit,
    ),
  )

  private def click(source: ClickSource, x: Float, y: Float, count: Int, modifiers: ModifierKey*): Event =
    Event.Click(
      node(1),
      source,
      Position(Pixels.unsafeFrom(x), Pixels.unsafeFrom(y)),
      modifiers.toSet,
      ClickCount.unsafeFrom(count),
    )

  private def position(x: Float, y: Float): Position = Position(Pixels.unsafeFrom(x), Pixels.unsafeFrom(y))

  private lazy val eventCases: List[(String, List[Event])] = List(
    "empty-batch"            -> List.empty,
    "click-sources"          -> List(
      click(ClickSource.Mouse, 160f, 100.5f, 1),
      click(ClickSource.Keyboard, 0f, -0f, 1),
      click(ClickSource.Touch, -1.5f, 2.25f, Int.MaxValue),
    ),
    "click-modifiers"        -> List(
      click(ClickSource.Mouse, 1f, 2f, 2, ModifierKey.Control),
      click(ClickSource.Mouse, 1f, 2f, 2, ModifierKey.Alt),
      click(ClickSource.Mouse, 1f, 2f, 2, ModifierKey.Shift),
      click(ClickSource.Mouse, 1f, 2f, 2, ModifierKey.Platform),
      click(ClickSource.Mouse, 1f, 2f, 2, ModifierKey.Function),
      click(ClickSource.Mouse, 1f, 2f, 2, ModifierKey.values.toList*),
    ),
    "mouse-down"             -> MouseButton
      .values
      .toList
      .map(Event.MouseDown(node(1), _, position(1.5f, -2f), Set(ModifierKey.Shift), ClickCount(2))),
    "mouse-up"               -> MouseButton
      .values
      .toList
      .map(Event.MouseUp(node(2), _, position(3f, 4f), Set.empty, ClickCount(1))),
    "mouse-move"             -> (None :: MouseButton.values.toList.map(Some(_)))
      .map(Event.MouseMove(node(1), position(5f, 6f), _, Set(ModifierKey.Shift))),
    "hover"                  -> List(Event.Hover(node(1), HoverEvent.Entered), Event.Hover(node(1), HoverEvent.Left)),
    "scroll"                 -> List(
      Event.Scroll(
        node(1),
        position(7f, 8f),
        ScrollDelta.InPixels(Pixels(0.5f), Pixels(-20f)),
        Set(ModifierKey.Shift),
      ),
      Event.Scroll(node(1), position(7f, 8f), ScrollDelta.InLines(Lines(0f), Lines(-3f)), Set.empty),
    ),
    "key-down"               -> List(
      Event.KeyDown(node(1), Keystroke(KeyName("a"), Some("A"), Set(ModifierKey.Shift)), KeyPress.New),
      Event.KeyDown(node(1), Keystroke(KeyName("ㅎ"), Some("한"), Set.empty), KeyPress.Held),
      Event.KeyDown(node(1), Keystroke(KeyName.Enter, None, Set.empty), KeyPress.New),
      Event.KeyDown(node(1), Keystroke(KeyName(""), Some(""), Set.empty), KeyPress.New),
    ),
    "key-up"                 -> List(
      Event.KeyUp(node(2), Keystroke(KeyName("a"), Some("A"), Set(ModifierKey.Shift))),
      Event.KeyUp(node(2), Keystroke(KeyName.Up, None, Set.empty)),
    ),
    "focus"                  -> List(Event.Focus(node(1))),
    "blur"                   -> List(Event.Blur(node(1))),
    "window-opened"          -> List(Event.WindowOpened(window(1))),
    "window-closed"          -> List(Event.WindowClosed(window(-1L))),
    "window-close-requested" -> List(Event.WindowCloseRequested(window(2))),
    "window-not-opened"      -> List(Event.WindowNotOpened(window(2), "창이 없음")),
    "start-failed"           -> List(
      Event.StartFailed(StartFailure.WindowNotOpened(window(1), "no display")),
      Event.StartFailed(StartFailure.FontNotLoaded("not a font: 글꼴")),
    ),
    "close-delayed"          -> List(Event.CloseDelayed),
    "image-failed"           -> List(Event.ImageFailed(ImageId(9L), "not an image: 그림")),
    "text-changed"           -> List(
      Event.TextChanged(node(8), TextRevision(1L), "하"),
      Event.TextChanged(node(8), TextRevision(-1L), ""),
    ),
    "rows-needed"            -> List(
      Event.RowsNeeded(node(9), RowIndex(40), RowCount(25), List(node(12), node(-1))),
      Event.RowsNeeded(node(9), RowIndex(0), RowCount(Int.MaxValue), List.empty),
    ),
    "action-called"          -> List(Event.ActionCalled(node(1), Action("검색"))),
    "dismissed"              -> List(Event.Dismissed(node(1))),
    "dropped"                -> List(
      Event.Dropped(
        node(1),
        node(-1),
        position(1f, 2f),
        Bounds(position(-3f, 4.5f), Pixels(5f), Pixels(6f)),
        Set(ModifierKey.Alt),
      )
    ),
    "files-dropped"          -> List(
      Event.FilesDropped(
        node(1),
        pickedFiles,
        position(1f, 2f),
        Bounds(position(-3f, 4.5f), Pixels(5f), Pixels(6f)),
        Set(ModifierKey.Shift),
      ),
      Event.FilesDropped(
        node(-1),
        List.empty,
        position(0f, 0f),
        Bounds(position(0f, 0f), Pixels(0f), Pixels(0f)),
        Set.empty,
      ),
    ),
    "paths-chosen"           -> List(
      Right(None),
      Right(Some(List(FilePath("/tmp/한글 파일.txt"), FilePath("/tmp/b")))),
      Left(FileDialogError.Unavailable),
      Left(FileDialogError.NotUnicode("/tmp/\ufffd.txt")),
      Left(FileDialogError.Failed("no dialog")),
      Left(FileDialogError.NotAllowed),
    ).map(Event.PathsChosen(RequestId(1L), _)),
    "files-chosen"           -> List(
      Right(None),
      Right(Some(pickedFiles)),
      Left(FileDialogError.Unavailable),
      Left(FileDialogError.NotUnicode("/tmp/\ufffd.txt")),
      Left(FileDialogError.Failed("no dialog")),
      Left(FileDialogError.NotAllowed),
    ).map(Event.FilesChosen(RequestId(1L), _)),
    "canvas-resized"         -> List(Event.CanvasResized(node(1), Pixels(320.5f), Pixels(0f))),
    "clipboard-read"         -> List(
      Right(None),
      Right(Some("é\n한글")),
      Left(ClipboardError.Unavailable),
      Left(ClipboardError.Denied("not allowed")),
    ).map(Event.ClipboardRead(RequestId(1L), _)),
    "several-messages"       -> List(
      Event.WindowOpened(window(1)),
      click(ClickSource.Mouse, 3f, 4f, 1),
      Event.WindowClosed(window(1)),
    ),
  )

  private val MaxU32: Long = 0xffffffffL

  private lazy val brokenCommandCases: List[(String, ProtocolError)] = List(
    "no-bytes"                    -> ProtocolError.CutOff(4, 0, 0),
    "magic-of-events"             -> ProtocolError.WrongMagic(0x45533447L),
    "wrong-version"               -> ProtocolError.WrongVersion(2L),
    "cut-off-header"              -> ProtocolError.CutOff(4, 2, 8),
    "count-too-large"             -> ProtocolError.LengthTooLarge(MaxU32, 6, 8),
    "missing-message"             -> ProtocolError.CutOff(2, 0, 26),
    "bytes-after-last-message"    -> ProtocolError.TrailingBytes(2, 18),
    "payload-length-too-large"    -> ProtocolError.LengthTooLarge(1L, 0, 14),
    "payload-too-short"           -> ProtocolError.CutOff(8, 7, 18),
    "payload-too-long"            -> ProtocolError.TrailingBytes(1, 18),
    "string-length-too-large"     -> ProtocolError.LengthTooLarge(MaxU32, 1, 26),
    "invalid-utf8"                -> ProtocolError.InvalidUtf8(30),
    "cut-off-utf8"                -> ProtocolError.InvalidUtf8(30),
    "row-count-too-large"         -> ProtocolError.NumberOutOfRange(NumberKind.RowCount, 26),
    "row-index-too-large"         -> ProtocolError.NumberOutOfRange(NumberKind.RowIndex, 39),
    "fraction-as-row-height"      -> ProtocolError.UnknownCode(CodeKind.LengthUnit, 2L, 30),
    "unknown-node-kind"           -> ProtocolError.UnknownCode(CodeKind.NodeKind, 7L, 26),
    "unknown-style-state"         -> ProtocolError.UnknownCode(CodeKind.StyleState, 7L, 26),
    "style-count-too-large"       -> ProtocolError.LengthTooLarge(2L, 2, 27),
    "unknown-style-property"      -> ProtocolError.UnknownCode(CodeKind.StyleProperty, 43L, 31),
    "unknown-style-property-name" -> ProtocolError.UnknownCode(CodeKind.StyleProperty, 0L, 32),
    "unknown-display"             -> ProtocolError.UnknownCode(CodeKind.Display, 3L, 32),
    "unknown-flex-direction"      -> ProtocolError.UnknownCode(CodeKind.FlexDirection, 4L, 32),
    "unknown-flex-wrap"           -> ProtocolError.UnknownCode(CodeKind.FlexWrap, 3L, 32),
    "unknown-align-items"         -> ProtocolError.UnknownCode(CodeKind.AlignItems, 7L, 32),
    "unknown-align-content"       -> ProtocolError.UnknownCode(CodeKind.AlignContent, 255L, 32),
    "unknown-cursor-style"        -> ProtocolError.UnknownCode(CodeKind.CursorStyle, 21L, 32),
    "unknown-overflow"            -> ProtocolError.UnknownCode(CodeKind.Overflow, 4L, 32),
    "opacity-too-large"           -> ProtocolError.NumberOutOfRange(NumberKind.Opacity, 32),
    "unknown-length-unit"         -> ProtocolError.UnknownCode(CodeKind.LengthUnit, 4L, 32),
    "auto-as-padding"             -> ProtocolError.UnknownCode(CodeKind.LengthUnit, 3L, 32),
    "fraction-as-border-width"    -> ProtocolError.UnknownCode(CodeKind.LengthUnit, 2L, 32),
    "pixels-nan"                  -> ProtocolError.NumberOutOfRange(NumberKind.Pixels, 33),
    "rems-infinity"               -> ProtocolError.NumberOutOfRange(NumberKind.Rems, 33),
    "fraction-negative-infinity"  -> ProtocolError.NumberOutOfRange(NumberKind.Fraction, 33),
    "flex-factor-negative"        -> ProtocolError.NumberOutOfRange(NumberKind.FlexFactor, 32),
    "child-index-too-large"       -> ProtocolError.NumberOutOfRange(NumberKind.ChildIndex, 26),
    "unknown-listener"            -> ProtocolError.UnknownCode(CodeKind.Listeners, 0x80000000L, 26),
    "unknown-shortcut-modifier"   -> ProtocolError.UnknownCode(CodeKind.Modifiers, 0x40L, 27),
    "key-binding-count-too-large" -> ProtocolError.LengthTooLarge(2L, 17, 18),
    "unknown-focusability"        -> ProtocolError.UnknownCode(CodeKind.Focusability, 3L, 26),
    "cut-off-tab-index"           -> ProtocolError.CutOff(4, 2, 27),
    "unknown-object-fit"          -> ProtocolError.UnknownCode(CodeKind.ObjectFit, 5L, 26),
    "unknown-image-colors"        -> ProtocolError.UnknownCode(CodeKind.ImageColors, 2L, 27),
    "unknown-image-source"        -> ProtocolError.UnknownCode(CodeKind.ImageSource, 2L, 26),
    "unknown-image-format"        -> ProtocolError.UnknownCode(CodeKind.ImageFormat, 9L, 27),
    "unknown-text-update"         -> ProtocolError.UnknownCode(CodeKind.TextUpdate, 2L, 34),
    "unknown-layer"               -> ProtocolError.UnknownCode(CodeKind.Layer, 4L, 26),
    "unknown-placement"           -> ProtocolError.UnknownCode(CodeKind.Placement, 2L, 27),
    "unknown-side"                -> ProtocolError.UnknownCode(CodeKind.Side, 4L, 28),
    "unknown-alignment"           -> ProtocolError.UnknownCode(CodeKind.Alignment, 3L, 29),
    "unknown-transition"          -> ProtocolError.UnknownCode(CodeKind.Presence, 2L, 26),
    "unknown-easing"              -> ProtocolError.UnknownCode(CodeKind.Easing, 4L, 31),
    "millis-out-of-range"         -> ProtocolError.NumberOutOfRange(NumberKind.Millis, 27),
    "unknown-animation"           -> ProtocolError.UnknownCode(CodeKind.Presence, 2L, 26),
    "unknown-repeat"              -> ProtocolError.UnknownCode(CodeKind.Repeat, 3L, 40),
    "unknown-drag"                -> ProtocolError.UnknownCode(CodeKind.Presence, 2L, 26),
    "unknown-paint"               -> ProtocolError.UnknownCode(CodeKind.Paint, 4L, 30),
    "paint-count-too-large"       -> ProtocolError.LengthTooLarge(1L, 8, 26),
    "unknown-path-step"           -> ProtocolError.UnknownCode(CodeKind.PathStep, 6L, 35),
    "unknown-arc-size"            -> ProtocolError.UnknownCode(CodeKind.ArcSize, 2L, 48),
    "unknown-arc-direction"       -> ProtocolError.UnknownCode(CodeKind.ArcDirection, 2L, 49),
    "unknown-text-align"          -> ProtocolError.UnknownCode(CodeKind.TextAlign, 3L, 43),
    "unknown-window-role"         -> ProtocolError.UnknownCode(CodeKind.WindowRole, 2L, 26),
    "unknown-path-kind"           -> ProtocolError.UnknownCode(CodeKind.PathKind, 2L, 26),
    "unknown-path-count"          -> ProtocolError.UnknownCode(CodeKind.PathCount, 2L, 27),
    "unknown-menu-item"           -> ProtocolError.UnknownCode(CodeKind.MenuItem, 4L, 30),
    "unknown-menu-mark"           -> ProtocolError.UnknownCode(CodeKind.MenuMark, 2L, 39),
    "unknown-menu-command"        -> ProtocolError.UnknownCode(CodeKind.MenuCommand, 13L, 35),
    "menu-count-too-large"        -> ProtocolError.LengthTooLarge(2L, 15, 18),
    "too-many-menu-levels"        -> ProtocolError.UnknownCode(CodeKind.MenuItem, 3L, 102),
    "image-length-too-large"      -> ProtocolError.LengthTooLarge(3L, 2, 28),
  )

  /** Each kind of item, each mark and each command. */
  private lazy val menus: List[Menu] = List(
    Menu("App", MenuCommand.values.toList.map(command => MenuItem.Standard(command.show, command))),
    Menu("파일")(
      MenuItem("열기", Action("open")),
      MenuItem.separator,
      MenuItem("Wrap", Action("wrap")).marked(MenuMark.Checked),
      MenuItem.submenu("Recent")(MenuItem("a", Action("a"))),
    ),
    Menu("", List.empty),
  )

  /** Each kind of paint and each kind of step. */
  private lazy val drawing: List[Paint] = {
    val red = Color.rgb(0xff0000)
    List(
      Paint.Rectangle(
        position(1f, 2f),
        Pixels(3f),
        Pixels(4f),
        Pixels(0.5f),
        Some(red),
        Some(PaintBorder(Pixels(1.5f), Color.rgba(0x0000ff80))),
      ),
      Paint.Rectangle(position(-1f, 0f), Pixels(0f), Pixels(0f), Pixels(0f), None, None),
      Paint.Fill(
        Path(
          Vector(
            PathStep.MoveTo(position(1f, 2f)),
            PathStep.LineTo(position(3f, 4f)),
            PathStep.CurveTo(position(5f, 6f), position(7f, 8f)),
            PathStep.CubicTo(position(9f, 10f), position(11f, 12f), position(13f, 14f)),
            PathStep.Close,
          )
        ),
        red,
      ),
      Paint.Stroke(
        Path(
          Vector(
            PathStep.ArcTo(position(1f, 2f), Pixels(3f), ArcSize.Small, ArcDirection.Clockwise),
            PathStep.ArcTo(position(1f, 2f), Pixels(3f), ArcSize.Large, ArcDirection.Counterclockwise),
          )
        ),
        Pixels(2f),
        red,
      ),
      Paint.Text("3개", position(1f, 2f), TextAlign.Center, Some(rem(1.5f)), Some(red)),
      Paint.Text("", position(0f, 0f), TextAlign.Start, None, None),
      Paint.Text("end", position(0f, 0f), TextAlign.End, None, None),
    )
  }

  /** A file with a path, one of a browser, and a folder. */
  private lazy val pickedFiles: List[PickedFile] = List(
    PickedFile(FilePlace.Path(FilePath("/tmp/한글 파일.txt")), ByteCount(10L), FileKind.File),
    PickedFile(FilePlace.Browser(FileId(7L), "한글 파일 1.txt"), ByteCount(Long.MaxValue), FileKind.File),
    PickedFile(FilePlace.Path(FilePath("/tmp/b")), ByteCount(0L), FileKind.Folder),
  )

  private lazy val brokenEventCases: List[(String, ProtocolError)] = List(
    "magic-of-commands"        -> ProtocolError.WrongMagic(0x43533447L),
    "wrong-version"            -> ProtocolError.WrongVersion(MaxU32),
    "unknown-click-source"     -> ProtocolError.UnknownCode(CodeKind.ClickSource, 3L, 26),
    "position-nan"             -> ProtocolError.NumberOutOfRange(NumberKind.Pixels, 31),
    "unknown-modifier"         -> ProtocolError.UnknownCode(CodeKind.Modifiers, 0xa0L, 35),
    "click-count-too-large"    -> ProtocolError.NumberOutOfRange(NumberKind.ClickCount, 36),
    "unknown-mouse-button"     -> ProtocolError.UnknownCode(CodeKind.MouseButton, 5L, 26),
    "unknown-pressed-button"   -> ProtocolError.UnknownCode(CodeKind.MouseButton, 5L, 34),
    "unknown-hover-event"      -> ProtocolError.UnknownCode(CodeKind.HoverEvent, 2L, 26),
    "unknown-scroll-unit"      -> ProtocolError.UnknownCode(CodeKind.ScrollUnit, 2L, 34),
    "scroll-lines-nan"         -> ProtocolError.NumberOutOfRange(NumberKind.Lines, 39),
    "unknown-key-press"        -> ProtocolError.UnknownCode(CodeKind.KeyPress, 2L, 33),
    "unknown-clipboard-result" -> ProtocolError.UnknownCode(CodeKind.ClipboardResult, 4L, 26),
    "unknown-paths-result"     -> ProtocolError.UnknownCode(CodeKind.PathsResult, 6L, 26),
    "unknown-files-result"     -> ProtocolError.UnknownCode(CodeKind.PathsResult, 6L, 26),
    "unknown-file-place"       -> ProtocolError.UnknownCode(CodeKind.FilePlace, 2L, 31),
    "file-size-too-large"      -> ProtocolError.NumberOutOfRange(NumberKind.FileSize, 36),
    "unknown-file-kind"        -> ProtocolError.UnknownCode(CodeKind.FileKind, 2L, 44),
    "too-many-files"           -> ProtocolError.LengthTooLarge(2L, 14, 27),
    "unknown-key-char"         -> ProtocolError.UnknownCode(CodeKind.KeyChar, 2L, 31),
    "unknown-start-failure"    -> ProtocolError.UnknownCode(CodeKind.StartFailure, 2L, 18),
    "invalid-utf8"             -> ProtocolError.InvalidUtf8(23),
    "payload-too-long"         -> ProtocolError.TrailingBytes(1, 26),
  )

  private val skipped: List[Int] = List(0x7fff, 0xffff)

  def testUnknownCommands: Result = withFile("unknown-messages/commands") { bytes =>
    CommandCodec.decode(bytes) ==== Right(Batch(List(Command.Quit), skipped))
  }

  def testUnknownEvents: Result = withFile("unknown-messages/events") { bytes =>
    EventCodec.decode(bytes) ==== Right(Batch(List(Event.WindowOpened(window(1))), skipped))
  }

  def testFileNames: Result = {
    def paths(category: String, names: List[String]): List[String] = names.map(name => s"$category/$name.hex")
    val expected                                                   =
      paths("commands", commandCases.map { case (name, _) => name }) ++
        paths("events", eventCases.map { case (name, _) => name }) ++
        paths("broken-commands", brokenCommandCases.map { case (name, _) => name }) ++
        paths("broken-events", brokenEventCases.map { case (name, _) => name }) ++
        paths("unknown-messages", List("commands", "events"))
    // `ReferenceTreeFixtureSpec` in `gpui4s-testkit` checks the files of the trees.
    FixtureFiles.all.keys.toList.filterNot(_.startsWith("trees/")).sorted ==== expected.sorted
  }

  /** `ordinal` is the place of a case in its enum. So a new case without a file makes these tests fail. */
  def testAllCommands: Result =
    commandCases.flatMap { case (_, commands) => commands.map(_.ordinal) }.distinct.sorted ====
      CommandCode.values.toList.map(_.ordinal)

  def testAllEvents: Result =
    eventCases.flatMap { case (_, events) => events.map(_.ordinal) }.distinct.sorted ====
      EventCode.values.toList.map(_.ordinal)

  def testAllStyleProperties: Result = {
    val used = commandCases.flatMap {
      case (_, commands) =>
        commands.collect { case Command.SetStyle(_, _, properties) => properties.map(_.ordinal) }.flatten
    }
    used.distinct.sorted ==== StylePropertyName.values.toList.map(_.ordinal)
  }

}
