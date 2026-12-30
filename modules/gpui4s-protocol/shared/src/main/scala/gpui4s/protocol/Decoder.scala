package gpui4s.protocol

import cats.syntax.all.*

import java.nio.charset.{CodingErrorAction, StandardCharsets}
import java.nio.{ByteBuffer, ByteOrder, CharBuffer}
import java.util.Arrays

/** A place in a batch. A decoder can read the bytes from `position` to `limit`.
  * `buffer` is little-endian. The decoders read it only at absolute places, so they do not change it.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final private[protocol] case class Cursor(buffer: ByteBuffer, position: Int, limit: Int)
private[protocol] object Cursor {

  def of(bytes: Array[Byte]): Cursor =
    Cursor(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN), 0, bytes.length)

  extension (cursor: Cursor) {
    def remaining: Int = cursor.limit - cursor.position

    def advance(count: Int): Cursor = cursor.copy(position = cursor.position + count)
  }
}

/** Reads a value at a cursor, and gives the cursor after the value.
  * It checks each length before it uses it, so it does not throw, and a wrong length does not allocate memory.
  */
final private[protocol] case class Decoder[A](run: Cursor => Either[ProtocolError, (Cursor, A)])
private[protocol] object Decoder {

  extension [A](decoder: Decoder[A]) {
    def map[B](f: A => B): Decoder[B] =
      Decoder(cursor => decoder.run(cursor).map { case (next, a) => (next, f(a)) })

    def flatMap[B](f: A => Decoder[B]): Decoder[B] =
      Decoder(cursor => decoder.run(cursor).flatMap { case (next, a) => f(a).run(next) })
  }

  def pure[A](a: A): Decoder[A] = Decoder(cursor => (cursor, a).asRight)

  def fromEither[A](either: Either[ProtocolError, A]): Decoder[A] =
    Decoder(cursor => either.map(a => (cursor, a)))

  def fail[A](error: ProtocolError): Decoder[A] = fromEither(error.asLeft)

  val position: Decoder[Int]  = Decoder(cursor => (cursor, cursor.position).asRight)
  val remaining: Decoder[Int] = Decoder(cursor => (cursor, cursor.remaining).asRight)

  private def fixed[A](size: Int)(read: (ByteBuffer, Int) => A): Decoder[A] =
    Decoder { cursor =>
      if (cursor.remaining >= size)
        (cursor.advance(size), read(cursor.buffer, cursor.position)).asRight
      else
        ProtocolError.CutOff(size, cursor.remaining, cursor.position).asLeft
    }

  val u8: Decoder[Int]    = fixed(1)((buffer, at) => buffer.get(at) & 0xff)
  val u16: Decoder[Int]   = fixed(2)((buffer, at) => buffer.getShort(at) & 0xffff)
  val u32: Decoder[Long]  = fixed(4)((buffer, at) => buffer.getInt(at) & 0xffffffffL)
  val u64: Decoder[Long]  = fixed(8)((buffer, at) => buffer.getLong(at))
  val f32: Decoder[Float] = fixed(4)((buffer, at) => java.lang.Float.intBitsToFloat(buffer.getInt(at)))

  /** Reads a length or a count of items that have at least `minSize` bytes each. */
  def length(minSize: Int): Decoder[Int] =
    for {
      at     <- position
      value  <- u32
      rest   <- remaining
      result <- if (value <= rest / minSize) pure(value.toInt) else fail(ProtocolError.LengthTooLarge(value, rest, at))
    } yield result

  /** Reads a length, and then runs `decoder` on that many bytes. The next decoder continues after them. */
  def section[A](decoder: Decoder[A]): Decoder[A] =
    length(1).flatMap { size =>
      Decoder { cursor =>
        val end = cursor.advance(size)
        decoder.run(cursor.copy(limit = end.position)).map { case (_, a) => (end, a) }
      }
    }

  /** Fails when bytes remain. */
  val end: Decoder[Unit] =
    for {
      at     <- position
      rest   <- remaining
      result <- if (rest <= 0) pure(()) else fail(ProtocolError.TrailingBytes(rest, at))
    } yield result

  /** Reads a length, and copies that many bytes. */
  val bytes: Decoder[Array[Byte]] = section(
    Decoder { cursor =>
      val copy = Arrays.copyOfRange(cursor.buffer.array, cursor.position, cursor.limit)
      (cursor.advance(cursor.remaining), copy).asRight
    }
  )

  val string: Decoder[String] = section(
    Decoder { cursor =>
      // A character of UTF-16 needs at least 1 byte in UTF-8, so the buffer is large enough.
      val output = CharBuffer.allocate(cursor.remaining)
      val result = StandardCharsets
        .UTF_8
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(cursor.buffer.array, cursor.position, cursor.remaining), output, true)
      if (result.isError)
        ProtocolError.InvalidUtf8(cursor.position).asLeft
      else
        (cursor.advance(cursor.remaining), new String(output.array, 0, output.position())).asRight
    }
  )

  /** `cats` runs it as a loop, so a large count does not overflow the stack. */
  def repeat[A](count: Int)(decoder: Decoder[A]): Decoder[List[A]] =
    Decoder { cursor =>
      (count, cursor, List.empty[A]).tailRecM[[B] =>> Either[ProtocolError, B], (Cursor, List[A])] {
        case (0, last, items) => (last, items.reverse).asRight.asRight
        case (left, current, items) =>
          decoder.run(current).map { case (next, item) => (left - 1, next, item :: items).asLeft }
      }
    }

  def list[A](minSize: Int)(decoder: Decoder[A]): Decoder[List[A]] =
    length(minSize).flatMap(count => repeat(count)(decoder))

  /** Reads a value that can be missing. */
  def option[A](decoder: Decoder[A]): Decoder[Option[A]] =
    for {
      at     <- position
      code   <- u8
      result <- code match {
                  case Presence.None => pure(none[A])
                  case Presence.Some => decoder.map(_.some)
                  case unknown => fail(ProtocolError.UnknownCode(CodeKind.Presence, unknown.toLong, at))
                }
    } yield result

  /** Reads a number, and gives an error at its position when `from` does not accept it. */
  def number[A, B](kind: NumberKind, raw: Decoder[A])(from: A => Either[String, B]): Decoder[B] =
    for {
      at     <- position
      a      <- raw
      result <- fromEither(from(a).leftMap(_ => ProtocolError.NumberOutOfRange(kind, at)))
    } yield result

  /** Reads a number from 0 to `Int.MaxValue`. A larger number becomes a negative `Int`, which `from` must not accept. */
  def nonNegativeInt[A](kind: NumberKind)(from: Int => Either[String, A]): Decoder[A] =
    number(kind, u32)(value => from(value.toInt))

  /** Reads a mask, and gives an error for the bits that `known` does not have. */
  def mask(kind: CodeKind, raw: Decoder[Long], known: Long): Decoder[Long] =
    for {
      at     <- position
      bits   <- raw
      result <- (bits & ~known) match {
                  case 0L => pure(bits)
                  case unknown => fail(ProtocolError.UnknownCode(kind, unknown, at))
                }
    } yield result

}
