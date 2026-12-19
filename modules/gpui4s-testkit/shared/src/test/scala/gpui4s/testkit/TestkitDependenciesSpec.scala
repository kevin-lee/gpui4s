package gpui4s.testkit

import cats.syntax.all.*
import effectie.instances.tries.fx.*
import effectie.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

import scala.util.{Success, Try}

/** Checks that `gpui4s-testkit` gets the libraries of `gpui4s-runtime` through its dependency on `gpui4s-runtime`.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object TestkitDependenciesSpec extends Properties {

  override def tests: List[Test] = List(
    property("the libraries of gpui4s-runtime are on the classpath of gpui4s-testkit", testRuntimeLibraries)
  )

  def testRuntimeLibraries: Property = for {
    a <- Gen.int(Range.linear(-1000, 1000)).log("a")
    b <- Gen.int(Range.linear(-1000, 1000)).log("b")
  } yield {
    val actual = (effectOf[Try](a), pureOf[Try](b)).mapN(_ + _)
    actual ==== Success(a + b)
  }

}
