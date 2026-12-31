package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.*

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.{Files, Path, Paths, StandardOpenOption}
import scala.annotation.tailrec
import scala.concurrent.{blocking, ExecutionContext, Future}

/** The files on the disk of the computer. It reads and writes on other threads, so the window reacts in the meantime.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
private[gpui4s] object DiskFiles extends FileAccess {

  override def read(file: PickedFile, range: ReadRange)(onDone: Either[FileReadError, FileContent] => Unit): Unit =
    onOtherThread {
      onDone(file.path match {
        case Some(path) =>
          Either
            .catchNonFatal(readNow(Paths.get(path.value), range))
            .leftMap(error => FileReadError.NotReadable(error.toString))
            .flatten
        case None => FileReadError.NotReadable("The file belongs to a browser").asLeft
      })
    }

  override val saving: FileSaving = FileSaving.ToPath { (path, content, onDone) =>
    onOtherThread {
      onDone(
        Either
          .catchNonFatal(Files.write(Paths.get(path.value), content.unsafeArray))
          .bimap(error => FileSaveError.NotWritten(path.name, error.toString), _ => ())
      )
    }
  }

  @SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
  private def onOtherThread(body: => Unit): Unit = {
    val _ = Future(blocking(body))(ExecutionContext.global)
  }

  /** It uses the size that the file has now, because it can differ from the one in the dialog. */
  private def readNow(path: Path, range: ReadRange): Either[FileReadError, FileContent] =
    if (Files.isDirectory(path)) {
      FileReadError.IsFolder.asLeft
    } else {
      val channel = FileChannel.open(path, StandardOpenOption.READ)
      try
        range.sliceOf(ByteCount.unsafeFrom(channel.size())).map { slice =>
          val bytes = new Array[Byte](slice.length)
          val _     = channel.position(slice.from)
          val count = fill(channel, ByteBuffer.wrap(bytes))
          FileContent.unsafeWrap(if (count < bytes.length) bytes.take(count) else bytes)
        }
      finally channel.close()
    }

  /** Gives the number of bytes. It is smaller than the buffer when another app made the file shorter. */
  @tailrec
  private def fill(channel: FileChannel, buffer: ByteBuffer): Int =
    if (buffer.hasRemaining && channel.read(buffer) >= 0) fill(channel, buffer) else buffer.position()

}
