package gpui4s.protocol

import cats.syntax.all.*
import gpui4s.core.*

/** The codec of a batch of events. In an app, the Rust shim encodes and Scala decodes.
  * Both functions are pure, and `decode` does not throw.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object EventCodec {

  def encode(events: List[Event]): Array[Byte] =
    BatchCodec.encode(Magic.Events, events)(write)

  def decode(bytes: Array[Byte]): Either[ProtocolError, Batch[Event]] =
    BatchCodec.decode(Magic.Events, bytes) { code =>
      EventCode.values.find(_.code === code).map(payload)
    }

  private def bit(key: ModifierKey): Int = key match {
    case ModifierKey.Control => 1
    case ModifierKey.Alt => 2
    case ModifierKey.Shift => 4
    case ModifierKey.Platform => 8
    case ModifierKey.Function => 16
  }

  private val modifiers: Decoder[Set[ModifierKey]] = {
    val all = ModifierKey.values.toList
    Decoder.mask(CodeKind.Modifiers, Decoder.u8.map(_.toLong), all.map(bit).sum.toLong).map { mask =>
      all.filter(key => (mask & bit(key).toLong) =!= 0L).toSet
    }
  }

  /** The first byte of the payload of `StartFailed`. */
  private object StartFailureCode {
    val WindowNotOpened: Int = 0
    val FontNotLoaded: Int   = 1
  }

  /** The first byte of a [[gpui4s.core.ScrollDelta]]. */
  private object ScrollUnit {
    val Pixels: Int = 0
    val Lines: Int  = 1
  }

  /** The byte before the text that a key types. */
  private object KeyCharCode {
    val Absent: Int  = 0
    val Present: Int = 1
  }

  /** The first byte of the answer in a `ClipboardRead`. */
  private object ClipboardResultCode {
    val NoText: Int      = 0
    val Text: Int        = 1
    val Unavailable: Int = 2
    val Denied: Int      = 3
  }

  private def writeClipboardResult(writer: ByteWriter, result: Either[ClipboardError, Option[String]]): Unit =
    result match {
      case Right(None) => writer.u8(ClipboardResultCode.NoText)
      case Right(Some(text)) =>
        writer.u8(ClipboardResultCode.Text)
        writer.string(text)
      case Left(ClipboardError.Unavailable) => writer.u8(ClipboardResultCode.Unavailable)
      case Left(ClipboardError.Denied(reason)) =>
        writer.u8(ClipboardResultCode.Denied)
        writer.string(reason)
    }

  private def writeModifiers(writer: ByteWriter, modifiers: Set[ModifierKey]): Unit =
    writer.u8(modifiers.toList.map(bit).sum)

  private def writeButton(
    writer: ByteWriter,
    node: NodeId,
    button: MouseButton,
    position: Position,
    modifiers: Set[ModifierKey],
    count: ClickCount,
  ): Unit = {
    writer.u64(node.value)
    CodeTable.mouseButton.write(writer, button)
    StyleCodec.writePosition(writer, position)
    writeModifiers(writer, modifiers)
    writer.u32(count.value)
  }

  private def writeKeystroke(writer: ByteWriter, keystroke: Keystroke): Unit = {
    writer.string(keystroke.key.value)
    keystroke.char match {
      case None => writer.u8(KeyCharCode.Absent)
      case Some(text) =>
        writer.u8(KeyCharCode.Present)
        writer.string(text)
    }
    writeModifiers(writer, keystroke.modifiers)
  }

  private def writeDelta(writer: ByteWriter, delta: ScrollDelta): Unit = delta match {
    case ScrollDelta.InPixels(x, y) =>
      writer.u8(ScrollUnit.Pixels)
      writer.f32(x.value)
      writer.f32(y.value)
    case ScrollDelta.InLines(x, y) =>
      writer.u8(ScrollUnit.Lines)
      writer.f32(x.value)
      writer.f32(y.value)
  }

  private def write(writer: ByteWriter, event: Event): Unit = event match {
    case Event.Click(node, source, position, modifiers, count) =>
      writer.message(EventCode.Click.code) { payload =>
        payload.u64(node.value)
        CodeTable.clickSource.write(payload, source)
        StyleCodec.writePosition(payload, position)
        writeModifiers(payload, modifiers)
        payload.u32(count.value)
      }
    case Event.MouseDown(node, button, position, modifiers, count) =>
      writer.message(EventCode.MouseDown.code)(writeButton(_, node, button, position, modifiers, count))
    case Event.MouseUp(node, button, position, modifiers, count) =>
      writer.message(EventCode.MouseUp.code)(writeButton(_, node, button, position, modifiers, count))
    case Event.MouseMove(node, position, pressed, modifiers) =>
      writer.message(EventCode.MouseMove.code) { payload =>
        payload.u64(node.value)
        StyleCodec.writePosition(payload, position)
        CodeTable.pressedButton.write(payload, pressed)
        writeModifiers(payload, modifiers)
      }
    case Event.Hover(node, event) =>
      writer.message(EventCode.Hover.code) { payload =>
        payload.u64(node.value)
        CodeTable.hoverEvent.write(payload, event)
      }
    case Event.Scroll(node, position, delta, modifiers) =>
      writer.message(EventCode.Scroll.code) { payload =>
        payload.u64(node.value)
        StyleCodec.writePosition(payload, position)
        writeDelta(payload, delta)
        writeModifiers(payload, modifiers)
      }
    case Event.KeyDown(node, keystroke, press) =>
      writer.message(EventCode.KeyDown.code) { payload =>
        payload.u64(node.value)
        writeKeystroke(payload, keystroke)
        CodeTable.keyPress.write(payload, press)
      }
    case Event.KeyUp(node, keystroke) =>
      writer.message(EventCode.KeyUp.code) { payload =>
        payload.u64(node.value)
        writeKeystroke(payload, keystroke)
      }
    case Event.Focus(node) =>
      writer.message(EventCode.Focus.code)(_.u64(node.value))
    case Event.Blur(node) =>
      writer.message(EventCode.Blur.code)(_.u64(node.value))
    case Event.TextChanged(node, revision, text) =>
      writer.message(EventCode.TextChanged.code) { payload =>
        payload.u64(node.value)
        payload.u64(revision.value)
        payload.string(text)
      }
    case Event.RowsNeeded(node, first, count, keep) =>
      writer.message(EventCode.RowsNeeded.code) { payload =>
        payload.u64(node.value)
        payload.u32(first.value)
        payload.u32(count.value)
        payload.list(keep)(id => payload.u64(id.value))
      }
    case Event.Dropped(target, source, position, Bounds(origin, width, height), modifiers) =>
      writer.message(EventCode.Dropped.code) { payload =>
        payload.u64(target.value)
        payload.u64(source.value)
        StyleCodec.writePosition(payload, position)
        StyleCodec.writePosition(payload, origin)
        payload.f32(width.value)
        payload.f32(height.value)
        writeModifiers(payload, modifiers)
      }
    case Event.FilesDropped(target, files, position, Bounds(origin, width, height), modifiers) =>
      writer.message(EventCode.FilesDropped.code) { payload =>
        payload.u64(target.value)
        DialogCodec.writeFiles(payload, files)
        StyleCodec.writePosition(payload, position)
        StyleCodec.writePosition(payload, origin)
        payload.f32(width.value)
        payload.f32(height.value)
        writeModifiers(payload, modifiers)
      }
    case Event.CanvasResized(node, width, height) =>
      writer.message(EventCode.CanvasResized.code) { payload =>
        payload.u64(node.value)
        payload.f32(width.value)
        payload.f32(height.value)
      }
    case Event.ActionCalled(node, action) =>
      writer.message(EventCode.ActionCalled.code) { payload =>
        payload.u64(node.value)
        payload.string(action.value)
      }
    case Event.Dismissed(node) =>
      writer.message(EventCode.Dismissed.code)(_.u64(node.value))
    case Event.WindowOpened(id) =>
      writer.message(EventCode.WindowOpened.code)(_.u64(id.value))
    case Event.WindowClosed(id) =>
      writer.message(EventCode.WindowClosed.code)(_.u64(id.value))
    case Event.WindowCloseRequested(id) =>
      writer.message(EventCode.WindowCloseRequested.code)(_.u64(id.value))
    case Event.WindowNotOpened(id, message) =>
      writer.message(EventCode.WindowNotOpened.code) { payload =>
        payload.u64(id.value)
        payload.string(message)
      }
    case Event.StartFailed(StartFailure.WindowNotOpened(id, message)) =>
      writer.message(EventCode.StartFailed.code) { payload =>
        payload.u8(StartFailureCode.WindowNotOpened)
        payload.u64(id.value)
        payload.string(message)
      }
    case Event.StartFailed(StartFailure.FontNotLoaded(message)) =>
      writer.message(EventCode.StartFailed.code) { payload =>
        payload.u8(StartFailureCode.FontNotLoaded)
        payload.string(message)
      }
    case Event.CloseDelayed =>
      writer.message(EventCode.CloseDelayed.code)(_ => ())
    case Event.ImageFailed(id, message) =>
      writer.message(EventCode.ImageFailed.code) { payload =>
        payload.u64(id.value)
        payload.string(message)
      }
    case Event.ClipboardRead(request, result) =>
      writer.message(EventCode.ClipboardRead.code) { payload =>
        payload.u64(request.value)
        writeClipboardResult(payload, result)
      }
    case Event.PathsChosen(request, result) =>
      writer.message(EventCode.PathsChosen.code) { payload =>
        payload.u64(request.value)
        DialogCodec.writePathsResult(payload, result)
      }
    case Event.FilesChosen(request, result) =>
      writer.message(EventCode.FilesChosen.code) { payload =>
        payload.u64(request.value)
        DialogCodec.writeFilesResult(payload, result)
      }
  }

  private val windowId: Decoder[WindowId] = Decoder.u64.map(WindowId(_))

  private val nodeId: Decoder[NodeId] = Decoder.u64.map(NodeId(_))

  private val clickCount: Decoder[ClickCount] = Decoder.nonNegativeInt(NumberKind.ClickCount)(ClickCount.from)

  private val lines: Decoder[Lines] = Decoder.number(NumberKind.Lines, Decoder.f32)(Lines.from)

  private val scrollDelta: Decoder[ScrollDelta] =
    for {
      at    <- Decoder.position
      unit  <- Decoder.u8
      delta <- unit match {
                 case ScrollUnit.Pixels =>
                   for {
                     x <- StyleCodec.pixels
                     y <- StyleCodec.pixels
                   } yield ScrollDelta.InPixels(x, y)
                 case ScrollUnit.Lines =>
                   for {
                     x <- lines
                     y <- lines
                   } yield ScrollDelta.InLines(x, y)
                 case unknown => Decoder.fail(ProtocolError.UnknownCode(CodeKind.ScrollUnit, unknown.toLong, at))
               }
    } yield delta

  private val keyChar: Decoder[Option[String]] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case KeyCharCode.Absent => Decoder.pure(none[String])
                  case KeyCharCode.Present => Decoder.string.map(_.some)
                  case unknown => Decoder.fail(ProtocolError.UnknownCode(CodeKind.KeyChar, unknown.toLong, at))
                }
    } yield result

  private val keystroke: Decoder[Keystroke] =
    for {
      key       <- Decoder.string
      char      <- keyChar
      modifiers <- modifiers
    } yield Keystroke(KeyName(key), char, modifiers)

  private def buttonEvent(
    toEvent: (NodeId, MouseButton, Position, Set[ModifierKey], ClickCount) => Event
  ): Decoder[Event] =
    for {
      node      <- nodeId
      button    <- CodeTable.mouseButton.decoder
      position  <- StyleCodec.position
      modifiers <- modifiers
      count     <- clickCount
    } yield toEvent(node, button, position, modifiers, count)

  private val startFailure: Decoder[StartFailure] =
    for {
      at      <- Decoder.position
      code    <- Decoder.u8
      failure <- code match {
                   case StartFailureCode.WindowNotOpened =>
                     for {
                       id      <- windowId
                       message <- Decoder.string
                     } yield StartFailure.WindowNotOpened(id, message)
                   case StartFailureCode.FontNotLoaded =>
                     Decoder.string.map(StartFailure.FontNotLoaded(_))
                   case unknown =>
                     Decoder.fail(ProtocolError.UnknownCode(CodeKind.StartFailure, unknown.toLong, at))
                 }
    } yield failure

  private val clipboardResult: Decoder[Either[ClipboardError, Option[String]]] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case ClipboardResultCode.NoText => Decoder.pure(none[String].asRight[ClipboardError])
                  case ClipboardResultCode.Text => Decoder.string.map(_.some.asRight[ClipboardError])
                  case ClipboardResultCode.Unavailable =>
                    Decoder.pure(ClipboardError.Unavailable.asLeft[Option[String]])
                  case ClipboardResultCode.Denied =>
                    Decoder.string.map(ClipboardError.Denied(_).asLeft[Option[String]])
                  case unknown =>
                    Decoder.fail(ProtocolError.UnknownCode(CodeKind.ClipboardResult, unknown.toLong, at))
                }
    } yield result

  private def payload(code: EventCode): Decoder[Event] = code match {
    case EventCode.Click =>
      for {
        node      <- nodeId
        source    <- CodeTable.clickSource.decoder
        position  <- StyleCodec.position
        modifiers <- modifiers
        count     <- clickCount
      } yield Event.Click(node, source, position, modifiers, count)
    case EventCode.MouseDown => buttonEvent(Event.MouseDown(_, _, _, _, _))
    case EventCode.MouseUp => buttonEvent(Event.MouseUp(_, _, _, _, _))
    case EventCode.MouseMove =>
      for {
        node      <- nodeId
        position  <- StyleCodec.position
        pressed   <- CodeTable.pressedButton.decoder
        modifiers <- modifiers
      } yield Event.MouseMove(node, position, pressed, modifiers)
    case EventCode.Hover =>
      for {
        node  <- nodeId
        event <- CodeTable.hoverEvent.decoder
      } yield Event.Hover(node, event)
    case EventCode.Scroll =>
      for {
        node      <- nodeId
        position  <- StyleCodec.position
        delta     <- scrollDelta
        modifiers <- modifiers
      } yield Event.Scroll(node, position, delta, modifiers)
    case EventCode.KeyDown =>
      for {
        node      <- nodeId
        keystroke <- keystroke
        press     <- CodeTable.keyPress.decoder
      } yield Event.KeyDown(node, keystroke, press)
    case EventCode.KeyUp =>
      for {
        node      <- nodeId
        keystroke <- keystroke
      } yield Event.KeyUp(node, keystroke)
    case EventCode.Focus => nodeId.map(Event.Focus(_))
    case EventCode.Blur => nodeId.map(Event.Blur(_))
    case EventCode.TextChanged =>
      for {
        node     <- nodeId
        revision <- Decoder.u64.map(TextRevision(_))
        text     <- Decoder.string
      } yield Event.TextChanged(node, revision, text)
    case EventCode.RowsNeeded =>
      for {
        node  <- nodeId
        first <- Decoder.nonNegativeInt(NumberKind.RowIndex)(RowIndex.from)
        count <- Decoder.nonNegativeInt(NumberKind.RowCount)(RowCount.from)
        keep  <- Decoder.list(8)(nodeId)
      } yield Event.RowsNeeded(node, first, count, keep)
    case EventCode.Dropped =>
      for {
        target    <- nodeId
        source    <- nodeId
        position  <- StyleCodec.position
        origin    <- StyleCodec.position
        width     <- StyleCodec.pixels
        height    <- StyleCodec.pixels
        modifiers <- modifiers
      } yield Event.Dropped(target, source, position, Bounds(origin, width, height), modifiers)
    case EventCode.FilesDropped =>
      for {
        target    <- nodeId
        files     <- DialogCodec.files
        position  <- StyleCodec.position
        origin    <- StyleCodec.position
        width     <- StyleCodec.pixels
        height    <- StyleCodec.pixels
        modifiers <- modifiers
      } yield Event.FilesDropped(target, files, position, Bounds(origin, width, height), modifiers)
    case EventCode.CanvasResized =>
      for {
        node   <- nodeId
        width  <- StyleCodec.pixels
        height <- StyleCodec.pixels
      } yield Event.CanvasResized(node, width, height)
    case EventCode.ActionCalled =>
      for {
        node   <- nodeId
        action <- Decoder.string
      } yield Event.ActionCalled(node, Action(action))
    case EventCode.Dismissed => nodeId.map(Event.Dismissed(_))
    case EventCode.WindowOpened => windowId.map(Event.WindowOpened(_))
    case EventCode.WindowClosed => windowId.map(Event.WindowClosed(_))
    case EventCode.WindowCloseRequested => windowId.map(Event.WindowCloseRequested(_))
    case EventCode.WindowNotOpened =>
      for {
        id      <- windowId
        message <- Decoder.string
      } yield Event.WindowNotOpened(id, message)
    case EventCode.StartFailed => startFailure.map(Event.StartFailed(_))
    case EventCode.CloseDelayed => Decoder.pure(Event.CloseDelayed)
    case EventCode.ImageFailed =>
      for {
        id      <- Decoder.u64.map(ImageId(_))
        message <- Decoder.string
      } yield Event.ImageFailed(id, message)
    case EventCode.ClipboardRead =>
      for {
        request <- Decoder.u64.map(RequestId(_))
        result  <- clipboardResult
      } yield Event.ClipboardRead(request, result)
    case EventCode.PathsChosen =>
      for {
        request <- Decoder.u64.map(RequestId(_))
        result  <- DialogCodec.pathsResult
      } yield Event.PathsChosen(request, result)
    case EventCode.FilesChosen =>
      for {
        request <- Decoder.u64.map(RequestId(_))
        result  <- DialogCodec.filesResult
      } yield Event.FilesChosen(request, result)
  }

}
