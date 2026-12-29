package gpui4s.protocol

import cats.syntax.all.*
import gpui4s.core.{ClickCount, ModifierKey, Position}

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

  private def write(writer: ByteWriter, event: Event): Unit = event match {
    case Event.Click(node, source, position, modifiers, count) =>
      writer.message(EventCode.Click.code) { payload =>
        payload.u64(node.value)
        CodeTable.clickSource.write(payload, source)
        payload.f32(position.x.value)
        payload.f32(position.y.value)
        payload.u8(modifiers.toList.map(bit).sum)
        payload.u32(count.value)
      }
    case Event.WindowOpened(id) =>
      writer.message(EventCode.WindowOpened.code)(_.u64(id.value))
    case Event.WindowClosed(id) =>
      writer.message(EventCode.WindowClosed.code)(_.u64(id.value))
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
  }

  private val windowId: Decoder[WindowId] = Decoder.u64.map(WindowId(_))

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

  private def payload(code: EventCode): Decoder[Event] = code match {
    case EventCode.Click =>
      for {
        node      <- Decoder.u64
        source    <- CodeTable.clickSource.decoder
        x         <- StyleCodec.pixels
        y         <- StyleCodec.pixels
        modifiers <- modifiers
        count     <- Decoder.nonNegativeInt(NumberKind.ClickCount)(ClickCount.from)
      } yield Event.Click(NodeId(node), source, Position(x, y), modifiers, count)
    case EventCode.WindowOpened => windowId.map(Event.WindowOpened(_))
    case EventCode.WindowClosed => windowId.map(Event.WindowClosed(_))
    case EventCode.StartFailed => startFailure.map(Event.StartFailed(_))
    case EventCode.CloseDelayed => Decoder.pure(Event.CloseDelayed)
  }

}
