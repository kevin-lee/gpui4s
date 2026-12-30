package gpui4s.core

import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-31
  */
object FilePathSpec extends Properties {

  override def tests: List[Test] = List(
    example("name gives the part after the last slash", testName)
  )

  def testName: Result = Result.all(
    List(
      FilePath("/tmp/한글 파일.txt").name ==== "한글 파일.txt",
      FilePath("/tmp/folder/").name ==== "folder",
      FilePath("a.txt").name ==== "a.txt",
      FilePath("/").name ==== "/",
      FilePath("").name ==== "",
    )
  )

}
