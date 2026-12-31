package gpui4s.core

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-31
  */
object PickedFileSpec extends Properties {

  override def tests: List[Test] = List(
    example("a file has a name on each platform, and a path only on the desktop", testName),
    property("a content keeps its bytes, also when the array changes later", testBytes),
    property("a content keeps a text with Korean", testText),
    example("bytes that are not UTF-8 become a replacement character", testWrongText),
    property("a file above the limit is too large, and each other one is read as a whole", testWhole),
    property("a part has the bytes that a list has at the same place", testPart),
    example("a part of a file of 10 GB is read, and a part that no array can have is too large", testLargeFile),
    example("a negative number of megabytes is 0", testMegabytes),
  )

  private def bytes(count: Long): ByteCount = ByteCount.unsafeFrom(count)

  def testName: Result = {
    def file(place: FilePlace): PickedFile = PickedFile(place, bytes(1L), FileKind.File)
    val path                               = FilePath("/tmp/새 폴더/한글 파일.txt")
    val desktop                            = file(FilePlace.Path(path))
    val browser                            = file(FilePlace.Browser(FileId(1L), "한글 파일 1.txt"))
    (desktop.name, desktop.path, browser.name, browser.path) ====
      (("한글 파일.txt", path.some, "한글 파일 1.txt", none[FilePath]))
  }

  def testBytes: Property =
    for {
      list <- Gen.byte(Range.constantFrom(0.toByte, Byte.MinValue, Byte.MaxValue)).list(Range.linear(1, 50)).forAll
    } yield {
      val array   = list.toArray
      val content = FileContent(array)
      array(0) = (array(0) + 1).toByte
      content.toArray(0) = (content.toArray(0) + 1).toByte
      Result.all(
        List(
          content.toArray.toList ==== list,
          content.length ==== list.length,
          content ==== FileContent(list.toArray),
          content.hashCode ==== FileContent(list.toArray).hashCode,
          Result.assert(content =!= FileContent(array)),
        )
      )
    }

  def testText: Property =
    for {
      text <- CoreGens.genText.forAll
    } yield FileContent.ofText(text).text ==== text

  def testWrongText: Result = FileContent(Array[Byte](97, -1)).text ==== "a\ufffd"

  def testWhole: Property =
    for {
      size  <- Gen.long(Range.linear(0L, 100L)).log("size")
      limit <- Gen.long(Range.linear(0L, 100L)).log("limit")
    } yield {
      val expected =
        if (size > limit) FileReadError.TooLarge(bytes(size), bytes(limit)).asLeft
        else ReadRange.Slice(0L, size.toInt).asRight
      ReadRange.Whole(bytes(limit)).sliceOf(bytes(size)) ==== expected
    }

  def testPart: Property =
    for {
      size   <- Gen.int(Range.linear(0, 50)).log("size")
      from   <- Gen.int(Range.linear(0, 60)).log("from")
      length <- Gen.int(Range.linear(0, 60)).log("length")
    } yield {
      val all = List.range(0, size)
      ReadRange
        .Part(bytes(from.toLong), bytes(length.toLong))
        .sliceOf(bytes(size.toLong))
        .map(slice => all.slice(slice.from.toInt, slice.from.toInt + slice.length)) ====
        Right(all.slice(from, from + length))
    }

  def testLargeFile: Result = {
    val size = bytes(10240L * 1048576L)
    val all  = bytes(Long.MaxValue)
    Result.all(
      List(
        ReadRange.Part(bytes(size.value - 5L), 1.mb).sliceOf(size) ==== Right(ReadRange.Slice(size.value - 5L, 5)),
        ReadRange.Part(all, all).sliceOf(size) ==== Right(ReadRange.Slice(size.value, 0)),
        ReadRange.Part(bytes(1L), all).sliceOf(size) ====
          Left(FileReadError.TooLarge(bytes(size.value - 1L), ReadRange.MaxLength)),
        ReadRange.Whole(all).sliceOf(size) ==== Left(FileReadError.TooLarge(size, ReadRange.MaxLength)),
        ReadRange.Whole(all).sliceOf(ReadRange.MaxLength) ==== Right(ReadRange.Slice(0L, Int.MaxValue - 8)),
      )
    )
  }

  def testMegabytes: Result = (2.mb.value, -1.mb.value) ==== ((2097152L, 0L))

}
