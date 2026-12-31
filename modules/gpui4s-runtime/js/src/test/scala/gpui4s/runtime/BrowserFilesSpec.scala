package gpui4s.runtime

import gpui4s.core.*

import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.scalajs.concurrent.JSExecutionContext
import scala.scalajs.js

/** The files of a browser with the `File` of Node.js and a shim that is not Rust.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
class BrowserFilesSpec extends munit.FunSuite {

  private given executionContext: ExecutionContext = JSExecutionContext.queue

  private def read(shim: FakeShim, id: Long, range: ReadRange): Future[Either[FileReadError, FileContent]] =
    readPlace(shim, FilePlace.Browser(FileId(id), "a"), range)

  private def readPlace(
    shim: FakeShim,
    place: FilePlace,
    range: ReadRange,
  ): Future[Either[FileReadError, FileContent]] = {
    val done = Promise[Either[FileReadError, FileContent]]()
    new WebBackend(shim).files.read(PickedFile(place, ByteCount(0L), FileKind.File), range)(done.success(_))
    done.future
  }

  private def shimWith(files: (Double, BrowserFile)*): FakeShim = {
    val shim = new FakeShim(0)
    shim.addFiles(files.toMap)
    shim
  }

  /** The part of a `File` that the backend uses. */
  @SuppressWarnings(Array("org.wartremover.warts.AsInstanceOf"))
  private def asFile(value: js.Any): BrowserFile = value.asInstanceOf[BrowserFile] // scalafix:ok

  private def fileOf(text: String): BrowserFile =
    asFile(js.Dynamic.newInstance(js.Dynamic.global.Blob)(js.Array(text)))

  test("the content, a part of it and an empty part arrive") {
    val shim = shimWith(7.0 -> fileOf("0123456789"), 8.0 -> fileOf("하나\n둘"))
    for {
      all   <- read(shim, 8L, ReadRange.Whole(1.mb))
      part  <- read(shim, 7L, ReadRange.Part(ByteCount(8L), 1.mb))
      empty <- read(shim, 7L, ReadRange.Part(1.mb, 1.mb))
    } yield assertEquals(List(all, part, empty).map(_.map(_.text)), List(Right("하나\n둘"), Right("89"), Right("")))
  }

  test("a file above the limit gives an error") {
    read(shimWith(1.0 -> fileOf("0123456789")), 1L, ReadRange.Whole(ByteCount(9L))).map { result =>
      assertEquals(result, Left(FileReadError.TooLarge(ByteCount(10L), ByteCount(9L))))
    }
  }

  test("an unknown file, a path and a browser that cannot read give a typed error") {
    val broken = asFile(
      js.Dynamic
        .literal(
          size = 1,
          slice = { (_: Double, _: Double) =>
            js.Dynamic.literal(arrayBuffer = () => js.Promise.reject(new js.TypeError("no permission")))
          }: js.Function2[Double, Double, js.Any],
        )
    )
    val shim   = shimWith(1.0 -> broken)
    for {
      unknown <- read(shim, 2L, ReadRange.Whole(1.mb))
      path    <- readPlace(shim, FilePlace.Path(FilePath("/a")), ReadRange.Whole(1.mb))
      failed  <- read(shim, 1L, ReadRange.Whole(1.mb))
    } yield {
      assertEquals(unknown, Left(FileReadError.NotReadable("The page does not have this file")))
      assertEquals(path, Left(FileReadError.NotReadable("A browser has no paths")))
      assertEquals(failed, Left(FileReadError.NotReadable("TypeError: no permission")))
    }
  }

  test("a download gets the name and the bytes, and an exception is a typed error") {
    def download(shim: FakeShim): Either[FileSaveError, Unit] = new WebBackend(shim).files.saving match {
      case FileSaving.Download(give) => give("한글 목록.txt", FileContent.ofText("둘"))
      case FileSaving.ToPath(_) => fail("a browser has no paths")
    }
    val shim                                                  = new FakeShim(0)
    assertEquals(download(shim), Right(()))
    assertEquals(shim.downloads, List("한글 목록.txt" -> "둘"))
    assertEquals(download(new FakeShim(1)), Left(FileSaveError.NotWritten("한글 목록.txt", "TypeError: no download")))
  }

}
