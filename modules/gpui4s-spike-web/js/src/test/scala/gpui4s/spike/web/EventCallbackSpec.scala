package gpui4s.spike.web

import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference
import scala.scalajs.js.typedarray.Uint8Array

/** @author Kevin Lee
  * @since 2026-12-29
  */
object EventCallbackSpec extends Properties {

  override def tests: List[Test] = List(
    property("each call gets its number and the length of its batch", testCalls),
    property("an exception goes to onFailure and not to the caller, and the next call works", testException),
  )

  private def genLengths: Gen[List[Int]] = Gen.int(Range.linear(0, 64)).list(Range.linear(1, 10))

  def testCalls: Property =
    for {
      lengths <- genLengths.log("lengths")
    } yield {
      val calls    = new AtomicReference(List.empty[EventCallback.Call])
      val callback = EventCallback.make(call => calls.set(call :: calls.get()), _ => ())
      lengths.foreach(length => callback(new Uint8Array(length)))
      calls.get().reverse ==== lengths.zipWithIndex.map {
        case (length, index) => EventCallback.Call(index + 1, length)
      }
    }

  def testException: Property =
    for {
      lengths <- genLengths.log("lengths")
    } yield {
      val failures = new AtomicReference(List.empty[String])
      val callback = EventCallback.make(
        call => sys.error(s"call ${call.number.toString}"),
        error => failures.set(error.getMessage :: failures.get()),
      )
      lengths.foreach(length => callback(new Uint8Array(length)))
      failures.get().reverse ==== lengths.indices.toList.map(index => s"call ${(index + 1).toString}")
    }

}
