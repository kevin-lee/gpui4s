package gpui4s.protocol

import gpui4s.core.*
import hedgehog.*

/** Generators for each message of the protocol.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ProtocolGens {

  import CoreGens.*

  def genId: Gen[Long]               = Gen.long(Range.linearFrom(0L, Long.MinValue, Long.MaxValue))
  def genNodeId: Gen[NodeId]         = genId.map(NodeId(_))
  def genWindowId: Gen[WindowId]     = genId.map(WindowId(_))
  def genImageId: Gen[ImageId]       = genId.map(ImageId(_))
  def genRevision: Gen[TextRevision] = genId.map(TextRevision(_))
  def genRequestId: Gen[RequestId]   = genId.map(RequestId(_))
  def genIndex: Gen[ChildIndex]      = Gen.int(Range.linear(0, Int.MaxValue)).map(ChildIndex.unsafeFrom)

  def genRowIndex: Gen[RowIndex] = Gen.int(Range.linear(0, Int.MaxValue)).map(RowIndex.unsafeFrom)
  def genRowCount: Gen[RowCount] = Gen.int(Range.linear(0, Int.MaxValue)).map(RowCount.unsafeFrom)

  /** The match has no wildcard, so a new property without a generator does not compile. */
  def genStyleProperty: Gen[StyleProperty] =
    genOf(StylePropertyName.values).flatMap {
      case StylePropertyName.Display => genOf(Display.values).map(StyleProperty.Display(_))
      case StylePropertyName.FlexDirection => genOf(FlexDirection.values).map(StyleProperty.FlexDirection(_))
      case StylePropertyName.FlexWrap => genOf(FlexWrap.values).map(StyleProperty.FlexWrap(_))
      case StylePropertyName.FlexGrow => genFactor.map(StyleProperty.FlexGrow(_))
      case StylePropertyName.FlexShrink => genFactor.map(StyleProperty.FlexShrink(_))
      case StylePropertyName.FlexBasis => genLength.map(StyleProperty.FlexBasis(_))
      case StylePropertyName.AlignItems => genOf(AlignItems.values).map(StyleProperty.AlignItems(_))
      case StylePropertyName.AlignSelf => genOf(AlignItems.values).map(StyleProperty.AlignSelf(_))
      case StylePropertyName.AlignContent => genOf(AlignContent.values).map(StyleProperty.AlignContent(_))
      case StylePropertyName.JustifyContent => genOf(AlignContent.values).map(StyleProperty.JustifyContent(_))
      case StylePropertyName.Width => genLength.map(StyleProperty.Width(_))
      case StylePropertyName.Height => genLength.map(StyleProperty.Height(_))
      case StylePropertyName.MinWidth => genLength.map(StyleProperty.MinWidth(_))
      case StylePropertyName.MinHeight => genLength.map(StyleProperty.MinHeight(_))
      case StylePropertyName.MaxWidth => genLength.map(StyleProperty.MaxWidth(_))
      case StylePropertyName.MaxHeight => genLength.map(StyleProperty.MaxHeight(_))
      case StylePropertyName.PaddingTop => genDefiniteLength.map(StyleProperty.PaddingTop(_))
      case StylePropertyName.PaddingRight => genDefiniteLength.map(StyleProperty.PaddingRight(_))
      case StylePropertyName.PaddingBottom => genDefiniteLength.map(StyleProperty.PaddingBottom(_))
      case StylePropertyName.PaddingLeft => genDefiniteLength.map(StyleProperty.PaddingLeft(_))
      case StylePropertyName.MarginTop => genLength.map(StyleProperty.MarginTop(_))
      case StylePropertyName.MarginRight => genLength.map(StyleProperty.MarginRight(_))
      case StylePropertyName.MarginBottom => genLength.map(StyleProperty.MarginBottom(_))
      case StylePropertyName.MarginLeft => genLength.map(StyleProperty.MarginLeft(_))
      case StylePropertyName.ColumnGap => genDefiniteLength.map(StyleProperty.ColumnGap(_))
      case StylePropertyName.RowGap => genDefiniteLength.map(StyleProperty.RowGap(_))
      case StylePropertyName.BorderTopWidth => genAbsoluteLength.map(StyleProperty.BorderTopWidth(_))
      case StylePropertyName.BorderRightWidth => genAbsoluteLength.map(StyleProperty.BorderRightWidth(_))
      case StylePropertyName.BorderBottomWidth => genAbsoluteLength.map(StyleProperty.BorderBottomWidth(_))
      case StylePropertyName.BorderLeftWidth => genAbsoluteLength.map(StyleProperty.BorderLeftWidth(_))
      case StylePropertyName.TopLeftRadius => genAbsoluteLength.map(StyleProperty.TopLeftRadius(_))
      case StylePropertyName.TopRightRadius => genAbsoluteLength.map(StyleProperty.TopRightRadius(_))
      case StylePropertyName.BottomRightRadius => genAbsoluteLength.map(StyleProperty.BottomRightRadius(_))
      case StylePropertyName.BottomLeftRadius => genAbsoluteLength.map(StyleProperty.BottomLeftRadius(_))
      case StylePropertyName.Background => genColor.map(StyleProperty.Background(_))
      case StylePropertyName.BorderColor => genColor.map(StyleProperty.BorderColor(_))
      case StylePropertyName.TextColor => genColor.map(StyleProperty.TextColor(_))
      case StylePropertyName.TextSize => genAbsoluteLength.map(StyleProperty.TextSize(_))
      case StylePropertyName.Opacity => genOpacity.map(StyleProperty.Opacity(_))
      case StylePropertyName.Cursor => genOf(CursorStyle.values).map(StyleProperty.Cursor(_))
      case StylePropertyName.OverflowX => genOf(Overflow.values).map(StyleProperty.OverflowX(_))
      case StylePropertyName.OverflowY => genOf(Overflow.values).map(StyleProperty.OverflowY(_))
    }

  def genAnyImageSource: Gen[ImageSource] =
    Gen.choice1(
      for {
        format <- genOf(ImageFormat.values)
        bytes  <- genBytes(Range.linear(0, 40))
      } yield ImageSource.bytes(format, ImageBytes(bytes)),
      genText.map(ImageSource.uri(_)),
    )

  def genAnimationProperties: Gen[AnimationProperties] =
    for {
      from     <- Gen.list(genStyleProperty, Range.linear(0, 5))
      to       <- Gen.list(genStyleProperty, Range.linear(0, 5))
      duration <- genMillis
      easing   <- genOf(Easing.values)
      repeat   <- genOf(Repeat.values)
    } yield AnimationProperties(from, to, duration, easing, repeat)

  def genCommand: Gen[Command] =
    Gen.choice1(
      for {
        id   <- genNodeId
        kind <- genOf(NodeKind.values)
      } yield Command.CreateNode(id, kind),
      genNodeId.map(Command.RemoveNode(_)),
      for {
        parent <- genNodeId
        index  <- genIndex
        child  <- genNodeId
      } yield Command.InsertChild(parent, index, child),
      for {
        parent <- genNodeId
        from   <- genIndex
        to     <- genIndex
      } yield Command.MoveChild(parent, from, to),
      for {
        parent <- genNodeId
        child  <- genNodeId
      } yield Command.RemoveChild(parent, child),
      for {
        id   <- genNodeId
        text <- genText
      } yield Command.SetText(id, text),
      for {
        id         <- genNodeId
        state      <- genOf(StyleState.values)
        properties <- Gen.list(genStyleProperty, Range.linear(0, 20))
      } yield Command.SetStyle(id, state, properties),
      for {
        id         <- genNodeId
        state      <- genOf(StyleState.values)
        properties <- Gen.list(genOf(StylePropertyName.values), Range.linear(0, 20))
      } yield Command.ClearStyle(id, state, properties),
      for {
        id     <- genNodeId
        events <- Gen.list(genOf(EventKind.values), Range.linear(0, 10))
      } yield Command.SetListeners(id, events.toSet),
      for {
        id      <- genNodeId
        actions <- Gen.list(genText.map(Action(_)), Range.linear(0, 5))
      } yield Command.SetActions(id, actions),
      for {
        id    <- genNodeId
        layer <- genLayer
      } yield Command.SetLayer(id, layer),
      for {
        id         <- genNodeId
        transition <- genTransition.option
      } yield Command.SetTransition(id, transition),
      for {
        id        <- genNodeId
        animation <- genAnimationProperties.option
      } yield Command.SetAnimation(id, animation),
      for {
        id     <- genNodeId
        paints <- Gen.list(genPaint, Range.linear(0, 5))
      } yield Command.SetDrawing(id, paints),
      for {
        id    <- genNodeId
        drag  <- genText.option
        drops <- Gen.list(genText, Range.linear(0, 4))
      } yield Command.SetDragDrop(id, drag, drops),
      Gen.list(genKeyBinding, Range.linear(0, 5)).map(Command.SetKeyBindings(_)),
      for {
        id           <- genNodeId
        focusability <- genFocusability
      } yield Command.SetFocusability(id, focusability),
      genNodeId.map(Command.FocusNode(_)),
      for {
        id    <- genNodeId
        image <- genImageId
      } yield Command.SetImage(id, image),
      for {
        id    <- genNodeId
        style <- genImageStyle
      } yield Command.SetImageStyle(id, style),
      for {
        id       <- genNodeId
        revision <- genRevision
        update   <- genOf(TextUpdate.values)
        text     <- genText
      } yield Command.SetFieldText(id, revision, update, text),
      for {
        id   <- genNodeId
        text <- genText
      } yield Command.SetPlaceholder(id, text),
      for {
        id      <- genNodeId
        count   <- genRowCount
        height  <- genAbsoluteLength
        indexes <- Gen.list(genRowIndex, Range.linear(0, 20))
      } yield Command.SetRows(id, count, height, indexes),
      Gen.list(genMenu, Range.linear(0, 3)).map(Command.SetMenus(_)),
      for {
        request <- genRequestId
        kind    <- genOf(PathKind.values)
        options <- genOpenOptions
      } yield Command.ChoosePaths(request, kind, options),
      for {
        request <- genRequestId
        options <- genSaveOptions
      } yield Command.ChooseSavePath(request, options),
      genText.map(Command.WriteClipboard(_)),
      genRequestId.map(Command.ReadClipboard(_)),
      for {
        id     <- genImageId
        source <- genAnyImageSource
      } yield Command.AddImage(id, source),
      genImageId.map(Command.RemoveImage(_)),
      for {
        id      <- genWindowId
        role    <- Gen.element1(WindowRole.Main, WindowRole.Extra)
        title   <- genText
        width   <- genPixels
        height  <- genPixels
        minimum <- (for {
                     width  <- genPixels
                     height <- genPixels
                   } yield WindowSize(width, height)).option
        root    <- genNodeId
      } yield Command.OpenWindow(id, role, WindowOptions(title, width, height, minimum), root),
      genWindowId.map(Command.BringWindowToFront(_)),
      genWindowId.map(Command.CloseWindow(_)),
      for {
        id    <- genWindowId
        title <- genText
      } yield Command.SetWindowTitle(id, title),
      Gen.constant(Command.Quit),
      for {
        message   <- genText
        detail    <- genText
        waitLabel <- genText
        quitLabel <- genText
      } yield Command.SetCloseQuestion(CloseQuestion(message, detail, waitLabel, quitLabel)),
      Gen.constant(Command.ClearCloseQuestion),
      Gen.constant(Command.AskBeforeQuit),
    )

  def genClipboardResult: Gen[Either[ClipboardError, Option[String]]] =
    Gen.choice1(
      genText.option.map(text => Right(text)),
      Gen.constant(Left(ClipboardError.Unavailable)),
      genText.map(reason => Left(ClipboardError.Denied(reason))),
    )

  def genFilePaths: Gen[List[FilePath]] = Gen.list(genFilePath, Range.linear(0, 4))

  def genPickedFiles: Gen[List[PickedFile]] = Gen.list(genPickedFile, Range.linear(0, 4))

  def genDialogResult[A](genChosen: Gen[A]): Gen[Either[FileDialogError, Option[A]]] =
    Gen.choice1(
      genChosen.option.map(chosen => Right(chosen)),
      Gen.constant(Left(FileDialogError.NotAllowed)),
      Gen.constant(Left(FileDialogError.Unavailable)),
      genText.map(path => Left(FileDialogError.NotUnicode(path))),
      genText.map(reason => Left(FileDialogError.Failed(reason))),
    )

  def genCommands: Gen[List[Command]] = Gen.list(genCommand, Range.linear(0, 20))

  def genEvent: Gen[Event] =
    Gen.choice1(
      for {
        node  <- genNodeId
        click <- genClickEvent
      } yield Event.Click(node, click.source, click.position, click.modifiers, click.count),
      for {
        node <- genNodeId
        down <- genMouseDownEvent
      } yield Event.MouseDown(node, down.button, down.position, down.modifiers, down.count),
      for {
        node <- genNodeId
        up   <- genMouseDownEvent
      } yield Event.MouseUp(node, up.button, up.position, up.modifiers, up.count),
      for {
        node <- genNodeId
        move <- genMouseMoveEvent
      } yield Event.MouseMove(node, move.position, move.pressedButton, move.modifiers),
      for {
        node  <- genNodeId
        event <- genOf(HoverEvent.values)
      } yield Event.Hover(node, event),
      for {
        node   <- genNodeId
        scroll <- genScrollEvent
      } yield Event.Scroll(node, scroll.position, scroll.delta, scroll.modifiers),
      for {
        node <- genNodeId
        down <- genKeyDownEvent
      } yield Event.KeyDown(node, down.keystroke, down.press),
      for {
        node      <- genNodeId
        keystroke <- genKeystroke
      } yield Event.KeyUp(node, keystroke),
      genNodeId.map(Event.Focus(_)),
      genNodeId.map(Event.Blur(_)),
      for {
        node     <- genNodeId
        revision <- genRevision
        text     <- genText
      } yield Event.TextChanged(node, revision, text),
      for {
        node  <- genNodeId
        first <- genRowIndex
        count <- genRowCount
        keep  <- Gen.list(genNodeId, Range.linear(0, 5))
      } yield Event.RowsNeeded(node, first, count, keep),
      for {
        node   <- genNodeId
        width  <- genPixels
        height <- genPixels
      } yield Event.CanvasResized(node, width, height),
      for {
        target    <- genNodeId
        source    <- genNodeId
        position  <- genPosition
        origin    <- genPosition
        width     <- genPixels
        height    <- genPixels
        modifiers <- genModifiers
      } yield Event.Dropped(target, source, position, Bounds(origin, width, height), modifiers),
      for {
        target    <- genNodeId
        files     <- genPickedFiles
        position  <- genPosition
        origin    <- genPosition
        width     <- genPixels
        height    <- genPixels
        modifiers <- genModifiers
      } yield Event.FilesDropped(target, files, position, Bounds(origin, width, height), modifiers),
      for {
        request <- genRequestId
        result  <- genDialogResult(genFilePaths)
      } yield Event.PathsChosen(request, result),
      for {
        request <- genRequestId
        result  <- genDialogResult(genPickedFiles)
      } yield Event.FilesChosen(request, result),
      for {
        node   <- genNodeId
        action <- genText
      } yield Event.ActionCalled(node, Action(action)),
      genNodeId.map(Event.Dismissed(_)),
      for {
        request <- genRequestId
        result  <- genClipboardResult
      } yield Event.ClipboardRead(request, result),
      genWindowId.map(Event.WindowOpened(_)),
      genWindowId.map(Event.WindowClosed(_)),
      genWindowId.map(Event.WindowCloseRequested(_)),
      for {
        id      <- genWindowId
        message <- genText
      } yield Event.WindowNotOpened(id, message),
      Gen.constant(Event.CloseDelayed),
      for {
        id      <- genImageId
        message <- genText
      } yield Event.ImageFailed(id, message),
      for {
        id      <- genWindowId
        message <- genText
      } yield Event.StartFailed(StartFailure.WindowNotOpened(id, message)),
      genText.map(message => Event.StartFailed(StartFailure.FontNotLoaded(message))),
    )

  def genEvents: Gen[List[Event]] = Gen.list(genEvent, Range.linear(0, 20))

  def genBytes(range: Range[Int]): Gen[Array[Byte]] =
    Gen.list(Gen.byte(Range.constantFrom(0.toByte, Byte.MinValue, Byte.MaxValue)), range).map(_.toArray)

}
