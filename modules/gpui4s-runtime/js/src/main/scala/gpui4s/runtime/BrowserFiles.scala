package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.*

import scala.concurrent.ExecutionContext
import scala.scalajs.concurrent.JSExecutionContext
import scala.scalajs.js
import scala.scalajs.js.typedarray.{int8Array2ByteArray, Int8Array}
import scala.util.{Failure, Success}

/** The files of a browser. The shim keeps the `File` objects, and the bytes go directly from the browser to Scala.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
final private[gpui4s] class BrowserFiles(shim: ShimWebFunctions) extends FileAccess {

  override def read(file: PickedFile, range: ReadRange)(onDone: Either[FileReadError, FileContent] => Unit): Unit =
    found(file).flatMap(found => range.sliceOf(BrowserFiles.sizeOf(found)).tupleLeft(found)) match {
      case Right((found, ReadRange.Slice(from, length))) =>
        given ExecutionContext = JSExecutionContext.queue
        // A browser can also throw in place of a failed promise.
        Either.catchNonFatal(found.slice(from.toDouble, (from + length.toLong).toDouble).arrayBuffer()) match {
          case Right(bytes) =>
            bytes.toFuture.onComplete {
              case Success(buffer) => onDone(BrowserFiles.contentOf(new Int8Array(buffer)))
              case Failure(error) => onDone(BrowserFiles.notReadable(error).asLeft)
            }
          case Left(error) => onDone(BrowserFiles.notReadable(error).asLeft)
        }
      case Left(error) => onDone(error.asLeft)
    }

  private def found(file: PickedFile): Either[FileReadError, BrowserFile] = file.place match {
    case FilePlace.Browser(id, _) =>
      Either
        .catchNonFatal(shim.fileOf(id.value.toDouble).toOption)
        .leftMap(BrowserFiles.notReadable)
        .flatMap(_.toRight(FileReadError.NotReadable("The page does not have this file")))
    case FilePlace.Path(_) => FileReadError.NotReadable("A browser has no paths").asLeft
  }

  override val saving: FileSaving = FileSaving.Download { (name, content) =>
    Either
      .catchNonFatal(shim.downloadFile(name, WebBackend.toUint8Array(content.unsafeArray)))
      .leftMap(error => FileSaveError.NotWritten(name, WebBackend.describe(error)))
  }

}
private object BrowserFiles {

  private def sizeOf(file: BrowserFile): ByteCount = ByteCount.unsafeFrom(file.size.toLong)

  /** The memory can be too small for the copy. */
  private def contentOf(bytes: Int8Array): Either[FileReadError, FileContent] =
    Either.catchNonFatal(FileContent.unsafeWrap(int8Array2ByteArray(bytes))).leftMap(notReadable)

  private def notReadable(error: Throwable): FileReadError = FileReadError.NotReadable(WebBackend.describe(error))
}
