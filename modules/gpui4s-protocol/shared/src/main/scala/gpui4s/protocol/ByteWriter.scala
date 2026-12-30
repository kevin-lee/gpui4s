package gpui4s.protocol

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/** Collects the bytes of a batch. All numbers are little-endian.
  * It is mutable, so an encoder must not let it leave the function that makes it.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final private[protocol] class ByteWriter {

  private val out: ByteArrayOutputStream = new ByteArrayOutputStream()

  def toBytes: Array[Byte] = out.toByteArray

  /** Writes the lowest 8 bits. */
  def u8(value: Int): Unit = out.write(value)

  def u16(value: Int): Unit = {
    u8(value)
    u8(value >>> 8)
  }

  def u32(value: Int): Unit = {
    u16(value)
    u16(value >>> 16)
  }

  def u64(value: Long): Unit = {
    u32(value.toInt)
    u32((value >>> 32).toInt)
  }

  def f32(value: Float): Unit = u32(java.lang.Float.floatToRawIntBits(value))

  /** Writes the length and the content. */
  def section(content: Array[Byte]): Unit = {
    u32(content.length)
    out.write(content, 0, content.length)
  }

  /** Writes UTF-8. An unpaired surrogate becomes a question mark. */
  def string(value: String): Unit = section(value.getBytes(StandardCharsets.UTF_8))

  def list[A](values: List[A])(write: A => Unit): Unit = {
    u32(values.length)
    values.foreach(write)
  }

  def option[A](value: Option[A])(write: A => Unit): Unit =
    value.fold(u8(Presence.None)) { a =>
      u8(Presence.Some)
      write(a)
    }

  /** Writes the operation code, the length of the payload, and the payload. */
  def message(code: Int)(writePayload: ByteWriter => Unit): Unit = {
    val payload = new ByteWriter()
    writePayload(payload)
    u16(code)
    section(payload.toBytes)
  }

}

/** The first byte of a value that can be missing. */
private[protocol] object Presence {
  val None: Int = 0
  val Some: Int = 1
}
