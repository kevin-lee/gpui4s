package gpui4s.protocol

import cats.syntax.all.*

/** The part of a codec that commands and events share: the header and the list of messages.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[protocol] object BatchCodec {

  /** The fewest bytes that a message can have: the operation code and the length of the payload. */
  private val MinMessageSize: Int = 6

  def encode[A](magic: Magic, messages: List[A])(write: (ByteWriter, A) => Unit): Array[Byte] = {
    val writer = new ByteWriter()
    writer.u32(magic.code)
    writer.u32(ProtocolVersion.Current)
    writer.list(messages)(write(writer, _))
    writer.toBytes
  }

  /** `payload` gives `None` for an operation code that it does not know. The decoder then skips the payload. */
  def decode[A](magic: Magic, bytes: Array[Byte])(
    payload: Int => Option[Decoder[A]]
  ): Either[ProtocolError, Batch[A]] = {
    val message: Decoder[Either[Int, A]] =
      Decoder.u16.flatMap { code =>
        payload(code) match {
          case Some(decoder) =>
            Decoder.section(
              for {
                a <- decoder
                _ <- Decoder.end
              } yield a.asRight[Int]
            )
          case None => Decoder.section(Decoder.pure(code.asLeft[A]))
        }
      }

    val batch: Decoder[Batch[A]] =
      for {
        _        <- expect(magic.code)(ProtocolError.WrongMagic(_))
        _        <- expect(ProtocolVersion.Current)(ProtocolError.WrongVersion(_))
        messages <- Decoder.list(MinMessageSize)(message)
        _        <- Decoder.end
      } yield {
        val (skipped, known) = messages.separate
        Batch(known, skipped)
      }

    batch.run(Cursor.of(bytes)).map { case (_, result) => result }
  }

  private def expect(expected: Int)(error: Long => ProtocolError): Decoder[Unit] =
    Decoder.u32.flatMap { found =>
      if (found === expected.toLong) Decoder.pure(()) else Decoder.fail(error(found))
    }

}

/** The first 4 bytes of a batch, as a little-endian number. */
private[protocol] enum Magic(val code: Int) {

  /** The bytes `G4SC`. */
  case Commands extends Magic(0x43533447)

  /** The bytes `G4SE`. */
  case Events extends Magic(0x45533447)
}
