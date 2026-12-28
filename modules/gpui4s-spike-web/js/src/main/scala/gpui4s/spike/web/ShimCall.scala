package gpui4s.spike.web

import cats.syntax.all.*

import scala.util.{Failure, Success, Try}

/** Calls a function of the shim and gives a typed result.
  *
  * A Rust panic is not an exception here: the JavaScript module of the shim catches it and returns a status.
  * Scala could not catch it on the WebAssembly output, because WebAssembly code cannot catch a trap.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ShimCall {

  def run(call: => Int): Either[ShimError, Unit] = Try(call) match {
    case Success(status) => ShimError.fromStatus(status)
    case Failure(error) => ShimError.UnexpectedException(describe(error)).asLeft[Unit]
  }

  /** The message of the exception, or its class name when it has no message. */
  def describe(throwable: Throwable): String =
    Option(throwable.getMessage).filter(_.nonEmpty).getOrElse(throwable.getClass.getName)

}
