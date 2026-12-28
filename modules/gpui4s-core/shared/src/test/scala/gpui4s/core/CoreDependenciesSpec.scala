package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import extras.cats.syntax.all.*
import extras.core.syntax.all.*
import hedgehog.*
import hedgehog.runner.*
import refined4s.*
import refined4s.modules.cats.derivation.*

/** Checks that the libraries of `gpui4s-core` compile and link on this platform: cats, refined4s, kittens and extras.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object CoreDependenciesSpec extends Properties {

  override def tests: List[Test] = List(
    property("refined4s: a Newtype keeps its value, and refined4s-cats gives it Eq and Show", testNewtype),
    property("refined4s: a Refined type accepts only the values that its predicate accepts", testRefined),
    property("kittens: a case class gets Eq and Show with derives", testKittens),
    property("extras-cats: eitherT puts an Either in an EitherT", testExtrasCats),
    property("extras-core: encodeToUnicode gives 6 characters for each character", testExtrasCore),
  )

  type SampleId = SampleId.Type
  object SampleId extends Newtype[Long], CatsEqShow[Long]

  type Percent = Percent.Type
  object Percent extends Refined[Int] {
    override inline def invalidReason(a: Int): String = expectedMessage("a number from 0 to 100")
    override inline def predicate(a: Int): Boolean    = a >= 0 && a <= 100
  }

  final case class Sample(id: SampleId, name: String) derives Eq, Show

  def testNewtype: Property =
    for {
      n <- Gen.long(Range.linearFrom(0L, Long.MinValue, Long.MaxValue)).log("n")
    } yield {
      val id = SampleId(n)
      Result.all(
        List(
          id.value ==== n,
          Result.diffNamed("Eq[SampleId] must say that equal values are equal", id, SampleId(n))(_ === _),
          id.show ==== n.show,
        )
      )
    }

  def testRefined: Property =
    for {
      n <- Gen.int(Range.linearFrom(50, -1000, 1000)).log("n")
    } yield {
      val expected = Option.when(n >= 0 && n <= 100)(n)
      Percent.from(n).toOption.map(_.value) ==== expected
    }

  def testKittens: Property = for {
    n    <- Gen.long(Range.linearFrom(0L, Long.MinValue, Long.MaxValue)).log("n")
    name <- Gen.string(Gen.alphaNum, Range.linear(0, 10)).log("name")
  } yield {
    val sample    = Sample(SampleId(n), name)
    val same      = Sample(SampleId(n), name)
    val different = Sample(SampleId(n), s"$name!")
    Result.all(
      List(
        Result.diffNamed("Eq[Sample] must say that equal values are equal", sample, same)(_ === _),
        Result.diffNamed("Eq[Sample] must say that different values are different", sample, different)(_ =!= _),
        sample.show ==== s"Sample(id = ${n.show}, name = $name)",
      )
    )
  }

  def testExtrasCats: Property =
    for {
      either <- Gen
                  .choice1(
                    Gen.int(Range.linear(0, 100)).map(_.asRight[String]),
                    Gen.string(Gen.alpha, Range.linear(1, 5)).map(_.asLeft[Int]),
                  )
                  .log("either")
    } yield either.eitherT[Option].value ==== Some(either)

  def testExtrasCore: Property =
    for {
      s <- Gen.string(Gen.alphaNum, Range.linear(0, 20)).log("s")
    } yield s.encodeToUnicode.length ==== (s.length * 6)

}
