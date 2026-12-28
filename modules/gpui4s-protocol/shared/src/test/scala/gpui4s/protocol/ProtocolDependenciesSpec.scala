package gpui4s.protocol

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*
import refined4s.*
import refined4s.modules.cats.derivation.*

/** Checks that `gpui4s-protocol` gets the libraries of `gpui4s-core` through its dependency on `gpui4s-core`.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object ProtocolDependenciesSpec extends Properties {

  override def tests: List[Test] = List(
    property("the libraries of gpui4s-core are on the classpath of gpui4s-protocol", testCoreLibraries)
  )

  type SampleVersion = SampleVersion.Type
  object SampleVersion extends Newtype[Int], CatsEqShow[Int]

  def testCoreLibraries: Property =
    for {
      n <- Gen.int(Range.linear(0, Int.MaxValue)).log("n")
    } yield {
      val version = SampleVersion(n)
      val same    = SampleVersion(n)
      Result.all(
        List(
          version.value ==== n,
          Result.diffNamed("Eq[SampleVersion] must say that equal values are equal", version, same)(_ === _),
          version.show ==== n.show,
        )
      )
    }

}
