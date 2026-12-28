package gpui4s.core

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object KeySpec extends Properties {

  override def tests: List[Test] = List(
    property("Key.from accepts each text that is not empty", testFrom),
    example("the compiler rejects an empty literal", testLiteral),
    example("a number and its text are different keys", testDifferent),
  )

  def testFrom: Property =
    for {
      text <- CoreGens.genText.log("text")
    } yield Key.from(text).toOption.map(_.show) ==== Option.when(text.nonEmpty)(s"\"$text\"")

  def testLiteral: Result = Result.all(
    List(
      Key("a").some ==== Key.from("a").toOption,
      Result.assert(!scala.compiletime.testing.typeChecks("""Key("")""")).log("an empty key"),
    )
  )

  def testDifferent: Result = Result.all(
    List(
      Result.assert(Key("1") =!= Key.Number(1L)),
      Key("1").show ==== "\"1\"",
      (Key.Number(1L): Key).show ==== "1",
    )
  )

}
