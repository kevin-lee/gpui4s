package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}

import java.nio.charset.StandardCharsets
import java.util.Arrays

/** The bytes of a file. They never change.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
final class FileContent private (private val bytes: Array[Byte]) {

  @SuppressWarnings(Array("org.wartremover.warts.Equals"))
  override def equals(other: Any): Boolean = other match {
    case that: FileContent => (this eq that) || Arrays.equals(bytes, that.bytes) // scalafix:ok
    case _ => false
  }

  override def hashCode: Int = Arrays.hashCode(bytes)

  override def toString: String = s"FileContent(${bytes.length.show} bytes)"
}
object FileContent {

  /** Copies the bytes. */
  def apply(bytes: Array[Byte]): FileContent = new FileContent(bytes.clone())

  /** The bytes of a text in UTF-8. */
  def ofText(text: String): FileContent = unsafeWrap(text.getBytes(StandardCharsets.UTF_8))

  /** Copies nothing, so the caller must not change the array. */
  private[gpui4s] def unsafeWrap(bytes: Array[Byte]): FileContent = new FileContent(bytes)

  given fileContentEq: Eq[FileContent]     = Eq.fromUniversalEquals
  given fileContentShow: Show[FileContent] = Show.fromToString

  extension (content: FileContent) {
    def length: Int = content.bytes.length

    /** A copy of the bytes. */
    def toArray: Array[Byte] = content.bytes.clone()

    /** The text in UTF-8. Bytes that are not valid become the replacement character `\uFFFD`. */
    def text: String = new String(content.bytes, StandardCharsets.UTF_8)

    /** The caller must not change the result. */
    private[gpui4s] def unsafeArray: Array[Byte] = content.bytes
  }
}

/** Which bytes of a file a command reads. */
enum ReadRange derives Eq, Show {

  /** All bytes of a file that has at most `limit` bytes. */
  case Whole(limit: ByteCount)

  /** At most `length` bytes, starting after the first `from` bytes. */
  case Part(from: ByteCount, length: ByteCount)
}
object ReadRange {

  /** An array of Scala cannot have more bytes on each platform. */
  val MaxLength: ByteCount = ByteCount(2147483639L)

  /** A part of a file that exists and that fits into an array. */
  final private[gpui4s] case class Slice(from: Long, length: Int) derives Eq, Show

  extension (range: ReadRange) {

    /** The bytes to read from a file of this size. A part after the end is empty. */
    private[gpui4s] def sliceOf(size: ByteCount): Either[FileReadError, Slice] = range match {
      case ReadRange.Whole(limit) =>
        val most = if (limit.value < MaxLength.value) limit else MaxLength
        Either.cond(size.value <= most.value, Slice(0L, size.value.toInt), FileReadError.TooLarge(size, most))
      case ReadRange.Part(from, length) =>
        val start = from.value.min(size.value)
        val found = length.value.min(size.value - start)
        Either.cond(
          found <= MaxLength.value,
          Slice(start, found.toInt),
          FileReadError.TooLarge(ByteCount.unsafeFrom(found), MaxLength),
        )
    }
  }
}

/** Why an app got no content of a file. */
enum FileReadError derives Eq, Show {

  /** The file, or the part of it, has more bytes than the limit. Nothing was read. */
  case TooLarge(size: ByteCount, limit: ByteCount)

  /** A folder has no content. */
  case IsFolder

  /** The platform could not read the file, for example because it is gone, or because the app has no permission. In a
    * browser, also a file that changed after the person selected it. `reason` is the text of the platform.
    */
  case NotReadable(reason: String)
}

/** What happened to the content of `Cmd.saveFile`. */
enum SaveResult derives Eq, Show {

  /** The person cancelled the dialog. In a browser, the app does not learn about it. */
  case Cancelled

  /** The whole content is in the file. */
  case Saved(path: FilePath)

  /** The browser got the content for a download. It can still ask the person, change the name or fail, and it tells the
    * page nothing about that.
    */
  case Downloading(name: String)
}

/** Why `Cmd.saveFile` did not save. */
enum FileSaveError derives Eq, Show {

  /** The dialog for the place of the file gave no path. */
  case NoPlace(error: FileDialogError)

  /** The platform could not write the file. A part of the content can be in it. `reason` is the text of the platform. */
  case NotWritten(name: String, reason: String)
}
