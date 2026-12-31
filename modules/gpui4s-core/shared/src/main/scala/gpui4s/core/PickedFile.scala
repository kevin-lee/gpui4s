package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import refined4s.*
import refined4s.modules.cats.derivation.*
import refined4s.types.all.*

/** A number of bytes. It is 0 or more: `64.mb`.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
type ByteCount = ByteCount.Type
object ByteCount extends InlinedNumericMin[Long], CatsEqShow[Long] {
  override inline def minValue: Long = 0L
}

extension (number: Int) {

  /** A number of megabytes with 1,048,576 bytes each. A negative number gives 0. */
  def mb: ByteCount = ByteCount.unsafeFrom(number.max(0).toLong * 1048576L)
}

enum FileKind derives Eq, Show {
  case File
  case Folder
}

/** The ID of a file in a browser. The page makes it, because a browser gives no path. */
type FileId = FileId.Type
object FileId extends Newtype[Long], CatsEqShow[Long]

/** How the platform finds a file again. */
enum FilePlace derives Eq, Show {
  case Path(path: FilePath)

  /** The ID is valid until the page closes or loads again. */
  case Browser(id: FileId, name: String)
}

/** A file or a folder that a person selected in a dialog or dropped on the window. It has no content:
  * {{{
  * case Msg.Opened(Right(Some(files))) => (model, files.map(file => Cmd.readFile(file)(Msg.Read(file, _))).combineAll)
  * }}}
  *
  * In a browser, each selection gives a new ID, so the same file is not equal to the one from before.
  *
  * @param size the size when the person selected the file. It is 0 for a folder, and for a file that the platform cannot
  *             find
  */
final case class PickedFile(place: FilePlace, size: ByteCount, kind: FileKind) derives Eq, Show
object PickedFile {

  extension (file: PickedFile) {

    /** The name with no folder, for example `한글 파일.txt`. */
    def name: String = file.place match {
      case FilePlace.Path(path) => path.name
      case FilePlace.Browser(_, name) => name
    }

    /** It is `None` in a browser. */
    def path: Option[FilePath] = file.place match {
      case FilePlace.Path(path) => path.some
      case FilePlace.Browser(_, _) => none
    }
  }
}
