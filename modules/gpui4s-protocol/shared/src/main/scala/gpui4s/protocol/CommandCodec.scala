package gpui4s.protocol

import cats.syntax.all.*
import gpui4s.core.{
  Action,
  CloseQuestion,
  Focusability,
  ImageBytes,
  ImageSource,
  ImageStyle,
  KeyBinding,
  KeyName,
  Shortcut,
  ShortcutKey,
  WindowOptions,
  WindowSize
}

/** The codec of a batch of commands. In an app, Scala encodes and the Rust shim decodes.
  * Both functions are pure, and `decode` does not throw.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object CommandCodec {

  def encode(commands: List[Command]): Array[Byte] =
    BatchCodec.encode(Magic.Commands, commands)(write)

  def decode(bytes: Array[Byte]): Either[ProtocolError, Batch[Command]] =
    BatchCodec.decode(Magic.Commands, bytes) { code =>
      CommandCode.values.find(_.code === code).map(payload)
    }

  private def bit(event: EventKind): Int = event match {
    case EventKind.Click => 1
    case EventKind.MouseDown => 2
    case EventKind.MouseUp => 4
    case EventKind.MouseMove => 8
    case EventKind.Hover => 16
    case EventKind.Scroll => 32
    case EventKind.KeyDown => 64
    case EventKind.KeyUp => 128
    case EventKind.Focus => 256
    case EventKind.Blur => 512
    case EventKind.Dismiss => 1024
  }

  private val events: Decoder[Set[EventKind]] = {
    val all = EventKind.values.toList
    Decoder.mask(CodeKind.Listeners, Decoder.u32, all.map(bit).sum.toLong).map { mask =>
      all.filter(event => (mask & bit(event).toLong) =!= 0L).toSet
    }
  }

  /** The first byte of a [[gpui4s.core.Focusability]]. */
  private object FocusabilityCode {
    val NotFocusable: Int = 0
    val Focusable: Int    = 1
    val TabStop: Int      = 2
  }

  private def writeFocusability(writer: ByteWriter, focusability: Focusability): Unit = focusability match {
    case Focusability.NotFocusable => writer.u8(FocusabilityCode.NotFocusable)
    case Focusability.Focusable => writer.u8(FocusabilityCode.Focusable)
    case Focusability.TabStop(index) =>
      writer.u8(FocusabilityCode.TabStop)
      // The bits of a negative number are the same for the `i32` in Rust.
      writer.u32(index)
  }

  private val focusability: Decoder[Focusability] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case FocusabilityCode.NotFocusable => Decoder.pure(Focusability.NotFocusable)
                  case FocusabilityCode.Focusable => Decoder.pure(Focusability.Focusable)
                  case FocusabilityCode.TabStop => Decoder.u32.map(bits => Focusability.TabStop(bits.toInt))
                  case unknown =>
                    Decoder.fail(ProtocolError.UnknownCode(CodeKind.Focusability, unknown.toLong, at))
                }
    } yield result

  /** The first byte of an [[gpui4s.core.ImageSource]]. */
  private object ImageSourceCode {
    val Bytes: Int = 0
    val Uri: Int   = 1
  }

  private def writeImageSource(writer: ByteWriter, source: ImageSource): Unit = source match {
    case ImageSource.Bytes(format, bytes) =>
      writer.u8(ImageSourceCode.Bytes)
      CodeTable.imageFormat.write(writer, format)
      writer.section(bytes.unsafeArray)
    case ImageSource.Uri(address) =>
      writer.u8(ImageSourceCode.Uri)
      writer.string(address)
  }

  private val imageSource: Decoder[ImageSource] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case ImageSourceCode.Bytes =>
                    for {
                      format <- CodeTable.imageFormat.decoder
                      bytes  <- Decoder.bytes
                    } yield ImageSource.bytes(format, ImageBytes(bytes))
                  case ImageSourceCode.Uri => Decoder.string.map(ImageSource.uri(_))
                  case unknown =>
                    Decoder.fail(ProtocolError.UnknownCode(CodeKind.ImageSource, unknown.toLong, at))
                }
    } yield result

  /** The keys that an event has too have the same bits as there. */
  private def shortcutBit(key: ShortcutKey): Int = key match {
    case ShortcutKey.Control => 1
    case ShortcutKey.Alt => 2
    case ShortcutKey.Shift => 4
    case ShortcutKey.Platform => 8
    case ShortcutKey.Function => 16
    case ShortcutKey.Secondary => 32
  }

  private val shortcutKeys: Decoder[Set[ShortcutKey]] = {
    val all = ShortcutKey.values.toList
    Decoder.mask(CodeKind.Modifiers, Decoder.u8.map(_.toLong), all.map(shortcutBit).sum.toLong).map { mask =>
      all.filter(key => (mask & shortcutBit(key).toLong) =!= 0L).toSet
    }
  }

  /** The empty key, the byte of the modifiers and the empty name. */
  private val MinKeyBindingSize: Int = 9

  private def writeKeyBinding(writer: ByteWriter, binding: KeyBinding): Unit = binding match {
    case KeyBinding(Shortcut(key, modifiers), action) =>
      writer.string(key.value)
      writer.u8(modifiers.toList.map(shortcutBit).sum)
      writer.string(action.value)
  }

  private val keyBinding: Decoder[KeyBinding] =
    for {
      key       <- Decoder.string
      modifiers <- shortcutKeys
      action    <- Decoder.string
    } yield KeyBinding(Shortcut(KeyName(key), modifiers), Action(action))

  private def write(writer: ByteWriter, command: Command): Unit = command match {
    case Command.CreateNode(id, kind) =>
      writer.message(CommandCode.CreateNode.code) { payload =>
        payload.u64(id.value)
        CodeTable.nodeKind.write(payload, kind)
      }
    case Command.RemoveNode(id) =>
      writer.message(CommandCode.RemoveNode.code)(_.u64(id.value))
    case Command.InsertChild(parent, index, child) =>
      writer.message(CommandCode.InsertChild.code) { payload =>
        payload.u64(parent.value)
        payload.u32(index.value)
        payload.u64(child.value)
      }
    case Command.MoveChild(parent, from, to) =>
      writer.message(CommandCode.MoveChild.code) { payload =>
        payload.u64(parent.value)
        payload.u32(from.value)
        payload.u32(to.value)
      }
    case Command.RemoveChild(parent, child) =>
      writer.message(CommandCode.RemoveChild.code) { payload =>
        payload.u64(parent.value)
        payload.u64(child.value)
      }
    case Command.SetText(id, text) =>
      writer.message(CommandCode.SetText.code) { payload =>
        payload.u64(id.value)
        payload.string(text)
      }
    case Command.SetStyle(id, state, properties) =>
      writer.message(CommandCode.SetStyle.code) { payload =>
        payload.u64(id.value)
        CodeTable.styleState.write(payload, state)
        payload.list(properties)(StyleCodec.write(payload, _))
      }
    case Command.ClearStyle(id, state, properties) =>
      writer.message(CommandCode.ClearStyle.code) { payload =>
        payload.u64(id.value)
        CodeTable.styleState.write(payload, state)
        payload.list(properties)(CodeTable.stylePropertyName.write(payload, _))
      }
    case Command.SetListeners(id, events) =>
      writer.message(CommandCode.SetListeners.code) { payload =>
        payload.u64(id.value)
        payload.u32(events.toList.map(bit).sum)
      }
    case Command.SetFocusability(id, focusability) =>
      writer.message(CommandCode.SetFocusability.code) { payload =>
        payload.u64(id.value)
        writeFocusability(payload, focusability)
      }
    case Command.FocusNode(id) =>
      writer.message(CommandCode.FocusNode.code)(_.u64(id.value))
    case Command.SetImage(id, image) =>
      writer.message(CommandCode.SetImage.code) { payload =>
        payload.u64(id.value)
        payload.u64(image.value)
      }
    case Command.SetImageStyle(id, ImageStyle(objectFit, colors)) =>
      writer.message(CommandCode.SetImageStyle.code) { payload =>
        payload.u64(id.value)
        CodeTable.objectFit.write(payload, objectFit)
        CodeTable.imageColors.write(payload, colors)
      }
    case Command.SetFieldText(id, revision, update, text) =>
      writer.message(CommandCode.SetFieldText.code) { payload =>
        payload.u64(id.value)
        payload.u64(revision.value)
        CodeTable.textUpdate.write(payload, update)
        payload.string(text)
      }
    case Command.SetPlaceholder(id, text) =>
      writer.message(CommandCode.SetPlaceholder.code) { payload =>
        payload.u64(id.value)
        payload.string(text)
      }
    case Command.SetRows(id, count, height, indexes) =>
      writer.message(CommandCode.SetRows.code) { payload =>
        payload.u64(id.value)
        payload.u32(count.value)
        StyleCodec.writeAbsoluteLength(payload, height)
        payload.list(indexes)(index => payload.u32(index.value))
      }
    case Command.SetActions(id, actions) =>
      writer.message(CommandCode.SetActions.code) { payload =>
        payload.u64(id.value)
        payload.list(actions)(action => payload.string(action.value))
      }
    case Command.SetLayer(id, layer) =>
      writer.message(CommandCode.SetLayer.code) { payload =>
        payload.u64(id.value)
        LayerCodec.write(payload, layer)
      }
    case Command.SetTransition(id, transition) =>
      writer.message(CommandCode.SetTransition.code) { payload =>
        payload.u64(id.value)
        MotionCodec.writeTransition(payload, transition)
      }
    case Command.SetAnimation(id, animation) =>
      writer.message(CommandCode.SetAnimation.code) { payload =>
        payload.u64(id.value)
        MotionCodec.writeAnimation(payload, animation)
      }
    case Command.SetDragDrop(id, drag, drops) =>
      writer.message(CommandCode.SetDragDrop.code) { payload =>
        payload.u64(id.value)
        payload.option(drag)(payload.string)
        payload.list(drops)(payload.string)
      }
    case Command.SetDrawing(id, paints) =>
      writer.message(CommandCode.SetDrawing.code) { payload =>
        payload.u64(id.value)
        payload.list(paints)(DrawingCodec.write(payload, _))
      }
    case Command.OpenWindow(id, role, options, rootNode) =>
      writer.message(CommandCode.OpenWindow.code) { payload =>
        payload.u64(id.value)
        payload.u8(CodeTable.windowRole.code(role))
        payload.string(options.title)
        payload.f32(options.width.value)
        payload.f32(options.height.value)
        payload.option(options.minimum) { minimum =>
          payload.f32(minimum.width.value)
          payload.f32(minimum.height.value)
        }
        payload.u64(rootNode.value)
      }
    case Command.CloseWindow(id) =>
      writer.message(CommandCode.CloseWindow.code)(_.u64(id.value))
    case Command.SetWindowTitle(id, title) =>
      writer.message(CommandCode.SetWindowTitle.code) { payload =>
        payload.u64(id.value)
        payload.string(title)
      }
    case Command.BringWindowToFront(id) =>
      writer.message(CommandCode.BringWindowToFront.code)(_.u64(id.value))
    case Command.Quit =>
      writer.message(CommandCode.Quit.code)(_ => ())
    case Command.SetCloseQuestion(CloseQuestion(message, detail, waitLabel, quitLabel)) =>
      writer.message(CommandCode.SetCloseQuestion.code) { payload =>
        payload.string(message)
        payload.string(detail)
        payload.string(waitLabel)
        payload.string(quitLabel)
      }
    case Command.ClearCloseQuestion =>
      writer.message(CommandCode.ClearCloseQuestion.code)(_ => ())
    case Command.AskBeforeQuit =>
      writer.message(CommandCode.AskBeforeQuit.code)(_ => ())
    case Command.AddImage(id, source) =>
      writer.message(CommandCode.AddImage.code) { payload =>
        payload.u64(id.value)
        writeImageSource(payload, source)
      }
    case Command.RemoveImage(id) =>
      writer.message(CommandCode.RemoveImage.code)(_.u64(id.value))
    case Command.WriteClipboard(text) =>
      writer.message(CommandCode.WriteClipboard.code)(_.string(text))
    case Command.ReadClipboard(request) =>
      writer.message(CommandCode.ReadClipboard.code)(_.u64(request.value))
    case Command.SetKeyBindings(bindings) =>
      writer.message(CommandCode.SetKeyBindings.code)(payload => payload.list(bindings)(writeKeyBinding(payload, _)))
    case Command.SetMenus(menus) =>
      writer.message(CommandCode.SetMenus.code)(payload => payload.list(menus)(MenuCodec.write(payload, _)))
    case Command.ChoosePaths(request, kind, options) =>
      writer.message(CommandCode.ChoosePaths.code) { payload =>
        payload.u64(request.value)
        CodeTable.pathKind.write(payload, kind)
        DialogCodec.writeOpenOptions(payload, options)
      }
    case Command.ChooseSavePath(request, options) =>
      writer.message(CommandCode.ChooseSavePath.code) { payload =>
        payload.u64(request.value)
        DialogCodec.writeSaveOptions(payload, options)
      }
  }

  private val nodeId: Decoder[NodeId]     = Decoder.u64.map(NodeId(_))
  private val windowId: Decoder[WindowId] = Decoder.u64.map(WindowId(_))

  private val windowSize: Decoder[WindowSize] =
    for {
      width  <- StyleCodec.pixels
      height <- StyleCodec.pixels
    } yield WindowSize(width, height)
  private val imageId: Decoder[ImageId]       = Decoder.u64.map(ImageId(_))

  private val requestId: Decoder[RequestId] = Decoder.u64.map(RequestId(_))

  private val index: Decoder[ChildIndex] = Decoder.nonNegativeInt(NumberKind.ChildIndex)(ChildIndex.from)

  private val rowCount: Decoder[RowCount] = Decoder.nonNegativeInt(NumberKind.RowCount)(RowCount.from)
  private val rowIndex: Decoder[RowIndex] = Decoder.nonNegativeInt(NumberKind.RowIndex)(RowIndex.from)

  private def payload(code: CommandCode): Decoder[Command] = code match {
    case CommandCode.CreateNode =>
      for {
        id   <- nodeId
        kind <- CodeTable.nodeKind.decoder
      } yield Command.CreateNode(id, kind)
    case CommandCode.RemoveNode => nodeId.map(Command.RemoveNode(_))
    case CommandCode.InsertChild =>
      for {
        parent <- nodeId
        at     <- index
        child  <- nodeId
      } yield Command.InsertChild(parent, at, child)
    case CommandCode.MoveChild =>
      for {
        parent <- nodeId
        from   <- index
        to     <- index
      } yield Command.MoveChild(parent, from, to)
    case CommandCode.RemoveChild =>
      for {
        parent <- nodeId
        child  <- nodeId
      } yield Command.RemoveChild(parent, child)
    case CommandCode.SetText =>
      for {
        id   <- nodeId
        text <- Decoder.string
      } yield Command.SetText(id, text)
    case CommandCode.SetStyle =>
      for {
        id         <- nodeId
        state      <- CodeTable.styleState.decoder
        properties <- Decoder.list(StyleCodec.MinPropertySize)(StyleCodec.decoder)
      } yield Command.SetStyle(id, state, properties)
    case CommandCode.ClearStyle =>
      for {
        id         <- nodeId
        state      <- CodeTable.styleState.decoder
        properties <- Decoder.list(1)(CodeTable.stylePropertyName.decoder)
      } yield Command.ClearStyle(id, state, properties)
    case CommandCode.SetListeners =>
      for {
        id     <- nodeId
        events <- events
      } yield Command.SetListeners(id, events)
    case CommandCode.SetFocusability =>
      for {
        id           <- nodeId
        focusability <- focusability
      } yield Command.SetFocusability(id, focusability)
    case CommandCode.FocusNode => nodeId.map(Command.FocusNode(_))
    case CommandCode.SetImage =>
      for {
        id    <- nodeId
        image <- imageId
      } yield Command.SetImage(id, image)
    case CommandCode.SetImageStyle =>
      for {
        id        <- nodeId
        objectFit <- CodeTable.objectFit.decoder
        colors    <- CodeTable.imageColors.decoder
      } yield Command.SetImageStyle(id, ImageStyle(objectFit, colors))
    case CommandCode.SetFieldText =>
      for {
        id       <- nodeId
        revision <- Decoder.u64.map(TextRevision(_))
        update   <- CodeTable.textUpdate.decoder
        text     <- Decoder.string
      } yield Command.SetFieldText(id, revision, update, text)
    case CommandCode.SetPlaceholder =>
      for {
        id   <- nodeId
        text <- Decoder.string
      } yield Command.SetPlaceholder(id, text)
    case CommandCode.SetRows =>
      for {
        id      <- nodeId
        count   <- rowCount
        height  <- StyleCodec.absoluteLength
        indexes <- Decoder.list(4)(rowIndex)
      } yield Command.SetRows(id, count, height, indexes)
    case CommandCode.SetActions =>
      for {
        id      <- nodeId
        actions <- Decoder.list(4)(Decoder.string.map(Action(_)))
      } yield Command.SetActions(id, actions)
    case CommandCode.SetLayer =>
      for {
        id    <- nodeId
        layer <- LayerCodec.decoder
      } yield Command.SetLayer(id, layer)
    case CommandCode.SetTransition =>
      for {
        id         <- nodeId
        transition <- MotionCodec.transition
      } yield Command.SetTransition(id, transition)
    case CommandCode.SetAnimation =>
      for {
        id        <- nodeId
        animation <- MotionCodec.animation
      } yield Command.SetAnimation(id, animation)
    case CommandCode.SetDragDrop =>
      for {
        id    <- nodeId
        drag  <- Decoder.option(Decoder.string)
        drops <- Decoder.list(4)(Decoder.string)
      } yield Command.SetDragDrop(id, drag, drops)
    case CommandCode.SetDrawing =>
      for {
        id     <- nodeId
        paints <- Decoder.list(DrawingCodec.MinPaintSize)(DrawingCodec.decoder)
      } yield Command.SetDrawing(id, paints)
    case CommandCode.OpenWindow =>
      for {
        id       <- windowId
        role     <- CodeTable.windowRole.decoder
        title    <- Decoder.string
        width    <- StyleCodec.pixels
        height   <- StyleCodec.pixels
        minimum  <- Decoder.option(windowSize)
        rootNode <- nodeId
      } yield Command.OpenWindow(id, role, WindowOptions(title, width, height, minimum), rootNode)
    case CommandCode.CloseWindow => windowId.map(Command.CloseWindow(_))
    case CommandCode.SetWindowTitle =>
      for {
        id    <- windowId
        title <- Decoder.string
      } yield Command.SetWindowTitle(id, title)
    case CommandCode.BringWindowToFront => windowId.map(Command.BringWindowToFront(_))
    case CommandCode.Quit => Decoder.pure(Command.Quit)
    case CommandCode.SetCloseQuestion =>
      for {
        message   <- Decoder.string
        detail    <- Decoder.string
        waitLabel <- Decoder.string
        quitLabel <- Decoder.string
      } yield Command.SetCloseQuestion(CloseQuestion(message, detail, waitLabel, quitLabel))
    case CommandCode.ClearCloseQuestion => Decoder.pure(Command.ClearCloseQuestion)
    case CommandCode.AskBeforeQuit => Decoder.pure(Command.AskBeforeQuit)
    case CommandCode.AddImage =>
      for {
        id     <- imageId
        source <- imageSource
      } yield Command.AddImage(id, source)
    case CommandCode.RemoveImage => imageId.map(Command.RemoveImage(_))
    case CommandCode.WriteClipboard => Decoder.string.map(Command.WriteClipboard(_))
    case CommandCode.ReadClipboard => requestId.map(Command.ReadClipboard(_))
    case CommandCode.SetKeyBindings =>
      Decoder.list(MinKeyBindingSize)(keyBinding).map(Command.SetKeyBindings(_))
    case CommandCode.SetMenus => Decoder.list(MenuCodec.MinMenuSize)(MenuCodec.decoder).map(Command.SetMenus(_))
    case CommandCode.ChoosePaths =>
      for {
        request <- requestId
        kind    <- CodeTable.pathKind.decoder
        options <- DialogCodec.openOptions
      } yield Command.ChoosePaths(request, kind, options)
    case CommandCode.ChooseSavePath =>
      for {
        request <- requestId
        options <- DialogCodec.saveOptions
      } yield Command.ChooseSavePath(request, options)
  }

}
