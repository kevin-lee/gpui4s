package gpui4s.protocol

import cats.Eq
import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object CodecSpec extends Properties {

  override def tests: List[Test] = List(
    property("a batch of commands round trips", testCommandRoundTrip),
    property("a batch of events round trips", testEventRoundTrip),
    property("each cut-off batch of commands gives an error", testCutOffCommands),
    property("each cut-off batch of events gives an error", testCutOffEvents),
    property("a changed batch of commands gives an error or a batch, and no exception", testChangedCommands),
    property("a changed batch of events gives an error or a batch, and no exception", testChangedEvents),
    property("random bytes after the header give an error or a batch, and no exception", testRandomPayload),
    property("random bytes give an error", testRandomBytes),
    example("an unpaired surrogate becomes a question mark", testUnpairedSurrogate),
  )

  private def roundTrip[A: Eq](
    messages: List[A],
    encode: List[A] => Array[Byte],
    decode: Array[Byte] => Either[ProtocolError, Batch[A]],
  ): Result = {
    val bytes   = encode(messages)
    val decoded = decode(bytes)
    Result.all(
      List(
        decoded ==== Right(Batch(messages, List.empty)),
        Result.diffNamed("Eq must say that the batches are equal", decoded.toOption.map(_.messages), messages.some)(
          _ === _
        ),
        // `==` says that 0.0 and -0.0 are equal, and the bytes do not.
        decoded.map(batch => encode(batch.messages).toList) ==== Right(bytes.toList),
      )
    )
  }

  def testCommandRoundTrip: Property =
    for {
      commands <- ProtocolGens.genCommands.log("commands")
    } yield roundTrip(commands, CommandCodec.encode, CommandCodec.decode)

  def testEventRoundTrip: Property =
    for {
      events <- ProtocolGens.genEvents.log("events")
    } yield roundTrip(events, EventCodec.encode, EventCodec.decode)

  /** Cuts at each place of the batch. */
  private def cutOff[A](bytes: Array[Byte], decode: Array[Byte] => Either[ProtocolError, Batch[A]]): Result =
    Result.all(
      Result.assert(bytes.nonEmpty).log("the batch must have bytes") ::
        bytes.indices.toList.map { length =>
          decode(bytes.take(length)) match {
            case Left(ProtocolError.CutOff(_, _, _)) | Left(ProtocolError.LengthTooLarge(_, _, _)) => Result.success
            case Left(error) => Result.failure.log(s"${length.show} bytes: ${error.show}")
            case Right(_) => Result.failure.log(s"${length.show} bytes: the decoder accepted the batch")
          }
        }
    )

  def testCutOffCommands: Property =
    for {
      commands <- Gen.list(ProtocolGens.genCommand, Range.linear(1, 3)).log("commands")
    } yield cutOff(CommandCodec.encode(commands), CommandCodec.decode)

  def testCutOffEvents: Property =
    for {
      events <- Gen.list(ProtocolGens.genEvent, Range.linear(1, 3)).log("events")
    } yield cutOff(EventCodec.encode(events), EventCodec.decode)

  /** The decoder must return. An exception makes the property fail. */
  private def returns[A](count: Int, decoded: Either[ProtocolError, Batch[A]]): Result =
    decoded match {
      case Left(error) => Result.assert(error.message.nonEmpty)
      case Right(batch) => Result.assert(batch.messages.length + batch.skipped.length <= count)
    }

  private def change(bytes: Array[Byte], at: Int, byte: Byte): Array[Byte] =
    if (bytes.isEmpty) bytes else bytes.updated(at % bytes.length, byte)

  private def genByte: Gen[Byte] =
    Gen.byte(Range.constantFrom(0.toByte, Byte.MinValue, Byte.MaxValue))

  def testChangedCommands: Property =
    for {
      commands <- Gen.list(ProtocolGens.genCommand, Range.linear(1, 5)).log("commands")
      at       <- Gen.int(Range.constant(0, 300)).log("at")
      byte     <- genByte.log("byte")
    } yield {
      val bytes = CommandCodec.encode(commands)
      Result.all(
        List(
          Result.assert(bytes.nonEmpty).log("the batch must have bytes"),
          returns(commands.length, CommandCodec.decode(change(bytes, at, byte))),
        )
      )
    }

  def testChangedEvents: Property =
    for {
      events <- Gen.list(ProtocolGens.genEvent, Range.linear(1, 5)).log("events")
      at     <- Gen.int(Range.constant(0, 300)).log("at")
      byte   <- genByte.log("byte")
    } yield {
      val bytes = EventCodec.encode(events)
      Result.all(
        List(
          Result.assert(bytes.nonEmpty).log("the batch must have bytes"),
          returns(events.length, EventCodec.decode(change(bytes, at, byte))),
        )
      )
    }

  def testRandomPayload: Property =
    for {
      count   <- Gen.int(Range.constant(0, 3)).log("count")
      code    <- Gen.int(Range.constant(0, 0x33)).log("code")
      payload <- ProtocolGens.genBytes(Range.linear(0, 64)).log("payload")
      rest    <- ProtocolGens.genBytes(Range.linear(0, 32)).log("rest")
    } yield {
      def bytes(direction: Char): Array[Byte] =
        "G4S".getBytes("UTF-8") ++
          Array[Byte](direction.toByte, 1, 0, 0, 0, count.toByte, 0, 0, 0) ++
          Array[Byte](code.toByte, 0, payload.length.toByte, 0, 0, 0) ++
          payload ++
          rest
      Result.all(
        List(
          returns(count, CommandCodec.decode(bytes('C'))),
          returns(count, EventCodec.decode(bytes('E'))),
        )
      )
    }

  def testRandomBytes: Property =
    for {
      bytes <- ProtocolGens.genBytes(Range.linear(0, 64)).log("bytes")
    } yield Result.all(
      List(
        Result.assert(CommandCodec.decode(bytes).isLeft),
        Result.assert(EventCodec.decode(bytes).isLeft),
      )
    )

  def testUnpairedSurrogate: Result = {
    val id       = NodeId(1L)
    val high     = 0xd83d.toChar.toString
    val low      = 0xde00.toChar.toString
    val commands = List(s"a${high}b", low, s"$low$high", s"$high$low").map(Command.SetText(id, _))
    CommandCodec.decode(CommandCodec.encode(commands)).map(_.messages) ====
      Right(List("a?b", "?", "??", "😀").map(Command.SetText(id, _)))
  }

}
