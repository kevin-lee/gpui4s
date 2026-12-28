package gpui4s.runtime

import cats.Monad
import cats.syntax.all.*
import effectie.core.*
import effectie.instances.tries.fx.*
import effectie.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

import scala.util.{Success, Try}

/** Checks that the libraries of `gpui4s-runtime` compile and link on this platform: effectie-core and effectie-syntax.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object RuntimeDependenciesSpec extends Properties {

  override def tests: List[Test] = List(
    property("effectie: Fx[Try] builds and runs an effect", testFxWithTry),
    property("effectie: catchNonFatalThrowable gives a failure as a Left", testCatchNonFatalThrowable),
  )

  def addOne[F[*]: Fx: Monad](n: Int): F[Int] =
    for {
      a <- effectOf[F](n)
      b <- pureOf[F](1)
    } yield a + b

  def testFxWithTry: Property =
    for {
      n <- Gen.int(Range.linear(-1000, 1000)).log("n")
    } yield addOne[Try](n) ==== Success(n + 1)

  def testCatchNonFatalThrowable: Property =
    for {
      message <- Gen.string(Gen.alphaNum, Range.linear(1, 10)).log("message")
    } yield {
      val error = new RuntimeException(message)
      errorOf[Try][Int](error).catchNonFatalThrowable ==== Success(Left(error))
    }

}
