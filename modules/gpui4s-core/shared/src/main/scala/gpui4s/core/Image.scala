package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}

import java.nio.charset.StandardCharsets
import java.util.Arrays

/** How the bytes of an image are written.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
enum ImageFormat derives Eq, Show {
  case Png
  case Jpeg
  case Webp
  case Gif

  /** Scalable Vector Graphics (SVG). `img` shows it with its own colors, and `svg` shows only its shape. */
  case Svg
  case Bmp
  case Tiff
  case Ico

  /** The formats with the file extensions `pbm`, `ppm` and `pgm`. */
  case Pnm
}

/** The content of an image file. It never changes, because it has its own copy of the bytes.
  *
  * Make it one time, for example in a `val`, and use it in each call of `view`. Two values with the same bytes are
  * equal, but the comparison of the same value is faster.
  *
  * @param hash the hash of the bytes, so that a map with images does not read all bytes again
  */
final class ImageBytes private (private val bytes: Array[Byte], private val hash: Int) {

  @SuppressWarnings(Array("org.wartremover.warts.Equals"))
  override def equals(other: Any): Boolean = other match {
    case that: ImageBytes => (this eq that) || (hash === that.hash && Arrays.equals(bytes, that.bytes)) // scalafix:ok
    case _ => false
  }

  override def hashCode: Int = hash

  override def toString: String = s"ImageBytes(${bytes.length.show} bytes)"
}
object ImageBytes {

  /** Copies the bytes. */
  def apply(bytes: Array[Byte]): ImageBytes = {
    val copy = bytes.clone()
    new ImageBytes(copy, Arrays.hashCode(copy))
  }

  /** The bytes of a text in UTF-8, for example of an SVG. */
  def ofText(text: String): ImageBytes = ImageBytes(text.getBytes(StandardCharsets.UTF_8))

  given imageBytesEq: Eq[ImageBytes]     = Eq.fromUniversalEquals
  given imageBytesShow: Show[ImageBytes] = Show.fromToString

  extension (imageBytes: ImageBytes) {
    def length: Int = imageBytes.bytes.length

    /** A copy of the bytes. */
    def toArray: Array[Byte] = imageBytes.bytes.clone()

    /** The caller must not change the result. */
    private[gpui4s] def unsafeArray: Array[Byte] = imageBytes.bytes
  }
}

/** Where the content of an image comes from.
  *
  * There is no file path, because a path cannot work in a browser. An app can read a file with `Cmd.readFile` and use
  * [[Bytes]].
  */
enum ImageSource derives Eq, Show {
  case Bytes(format: ImageFormat, bytes: ImageBytes)

  /** An absolute address, for example `https://example.com/picture.png`. The backend loads it, and finds the format
    * itself. In a browser, a server with a different origin must allow the download with Cross-Origin Resource Sharing
    * (CORS).
    */
  case Uri(address: String)
}
object ImageSource {
  def bytes(format: ImageFormat, bytes: ImageBytes): ImageSource = ImageSource.Bytes(format, bytes)

  def uri(address: String): ImageSource = ImageSource.Uri(address)
}

/** How an image gets the size of its element. It has the cases of GPUI. */
enum ObjectFit derives Eq, Show {

  /** The image fills the element, and its shape can change. */
  case Fill

  /** The whole image shows, as large as possible. This is the default. */
  case Contain

  /** The image fills the element, and the parts outside do not show. */
  case Cover

  /** As `Contain`, but never larger than the image itself. */
  case ScaleDown

  /** The image has its own size, from the top left corner of the element. */
  case None
}

enum ImageColors derives Eq, Show {
  case Original
  case Grayscale
}

/** How an image looks in its element. */
final case class ImageStyle(objectFit: ObjectFit, colors: ImageColors) derives Eq, Show
object ImageStyle {
  val default: ImageStyle = ImageStyle(ObjectFit.Contain, ImageColors.Original)
}
