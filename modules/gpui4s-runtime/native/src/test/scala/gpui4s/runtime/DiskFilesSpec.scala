package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.*

import java.nio.file.{Files, Path}
import scala.concurrent.{ExecutionContext, Future, Promise}

/** Reads and writes real files in a new temporary folder. Each test deletes only what it made.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
class DiskFilesSpec extends munit.FunSuite {

  private given executionContext: ExecutionContext = munitExecutionContext

  private def withFolder[A](test: Path => Future[A]): Future[A] = {
    val folder = Files.createTempDirectory("gpui4s 한글 폴더")
    test(folder).andThen {
      case _ =>
        List("한글 파일 1.txt", "목록.txt").foreach(name => Files.deleteIfExists(folder.resolve(name)))
        Files.delete(folder)
    }
  }

  private def fileAt(path: Path): PickedFile =
    PickedFile(FilePlace.Path(FilePath(path.toString)), ByteCount(0L), FileKind.File)

  private def read(file: PickedFile, range: ReadRange): Future[Either[FileReadError, FileContent]] = {
    val done = Promise[Either[FileReadError, FileContent]]()
    DiskFiles.read(file, range)(done.success(_))
    done.future
  }

  private def write(path: Path, content: FileContent): Future[Either[FileSaveError, Unit]] = {
    val done = Promise[Either[FileSaveError, Unit]]()
    DiskFiles.saving match {
      case FileSaving.ToPath(write) => write(FilePath(path.toString), content, done.success(_))
      case FileSaving.Download(_) => done.failure(new AssertionError("the desktop has paths"))
    }
    done.future
  }

  test("a file has the content that was written, and a second one replaces it") {
    withFolder { folder =>
      val path  = folder.resolve("한글 파일 1.txt")
      val bytes = FileContent(Array.tabulate[Byte](300000)(_.toByte))
      for {
        first  <- write(path, bytes)
        large  <- read(fileAt(path), ReadRange.Whole(1.mb))
        second <- write(path, FileContent.ofText("둘"))
        small  <- read(fileAt(path), ReadRange.Whole(1.mb))
      } yield {
        assertEquals((first, second), (Right(()), Right(())))
        assertEquals(large, Right(bytes))
        assertEquals(small.map(_.text), Right("둘"))
      }
    }
  }

  test("a part starts at its place and ends at the end of the file") {
    withFolder { folder =>
      val path                                                                  = folder.resolve("한글 파일 1.txt")
      def part(from: Long, length: Long): Future[Either[FileReadError, String]] =
        read(fileAt(path), ReadRange.Part(ByteCount.unsafeFrom(from), ByteCount.unsafeFrom(length)))
          .map(_.map(_.text))
      for {
        _     <- write(path, FileContent.ofText("0123456789"))
        parts <- Future.sequence(List(part(2L, 3L), part(8L, 100L), part(20L, 5L)))
      } yield assertEquals(parts, List("234", "89", "").map(_.asRight[FileReadError]))
    }
  }

  test("the limit counts for the size that the file has now") {
    withFolder { folder =>
      val path = folder.resolve("한글 파일 1.txt")
      for {
        _      <- write(path, FileContent.ofText("0123456789"))
        result <- read(fileAt(path), ReadRange.Whole(ByteCount(9L)))
      } yield assertEquals(result, Left(FileReadError.TooLarge(ByteCount(10L), ByteCount(9L))))
    }
  }

  test("a folder, a file that is gone and a file of a browser give a typed error") {
    withFolder { folder =>
      val browser = PickedFile(FilePlace.Browser(FileId(1L), "a"), ByteCount(1L), FileKind.File)
      for {
        directory <- read(fileAt(folder), ReadRange.Whole(1.mb))
        gone      <- read(fileAt(folder.resolve("없음.txt")), ReadRange.Whole(1.mb))
        other     <- read(browser, ReadRange.Whole(1.mb))
      } yield {
        assertEquals(directory, Left(FileReadError.IsFolder))
        assert(clue(gone).left.exists {
          case FileReadError.NotReadable(reason) => reason.contains("없음.txt"); case _ => false
        })
        assertEquals(other, Left(FileReadError.NotReadable("The file belongs to a browser")))
      }
    }
  }

  test("a file that cannot be written gives a typed error with its name") {
    withFolder { folder =>
      write(folder.resolve("없는 폴더").resolve("목록.txt"), FileContent.ofText("a")).map { result =>
        assert(clue(result).left.exists {
          case FileSaveError.NotWritten("목록.txt", reason) => reason.nonEmpty
          case _ => false
        })
      }
    }
  }

}
