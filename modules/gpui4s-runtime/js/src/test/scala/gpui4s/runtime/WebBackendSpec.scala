package gpui4s.runtime

import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference
import scala.scalajs.js
import scala.scalajs.js.typedarray.{Int8Array, Uint8Array}

/** Uses a shim that is not Rust, so it needs no browser. The browser test of `test-gpui4s-web` uses the real one.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object WebBackendSpec extends Properties {

  override def tests: List[Test] = List(
    property("each byte crosses the boundary in both directions", testBytes),
    property("a status of the shim becomes the typed error, with the reason of a rejected batch", testStatuses),
    property("a JavaScript exception and a Scala exception become a typed error", testExceptions),
    property("a request reaches its own callback", testRequest),
    example("an exception of the event callback does not go back into the shim", testCallbackException),
    example("start stops when the shim does not accept the callbacks", testCallbacksNotAccepted),
  )

  private def genBytes: Gen[Array[Byte]] =
    Gen.byte(Range.linearFrom(0, Byte.MinValue, Byte.MaxValue)).list(Range.linear(0, 300)).map(_.toArray)

  private def startWith(shim: FakeShim, onEvent: Array[Byte] => Unit): Either[BackendError, Unit] =
    new WebBackend(shim).start(Array[Byte](1), Backend.Callbacks(onEvent, () => (), _ => ()))

  def testBytes: Property =
    for {
      config <- genBytes.log("config")
      batch  <- genBytes.log("batch")
      events <- genBytes.log("events")
    } yield {
      val shim     = new FakeShim(0)
      val backend  = new WebBackend(shim)
      val received = new AtomicReference(List.empty[Byte])
      val started  = backend.start(config, Backend.Callbacks(bytes => received.set(bytes.toList), () => (), _ => ()))
      val applied  = backend.apply(batch)
      shim.sendEvents(events)
      Result.all(
        List(
          backend.protocolVersion ==== 7,
          started ==== Right(()),
          applied ==== Right(()),
          shim.batches ==== List(config.toList, batch.toList),
          received.get ==== events.toList,
        )
      )
    }

  def testRequest: Property =
    for {
      request <- genBytes.log("request")
    } yield {
      val shim     = new FakeShim(0)
      val received = new AtomicReference(List.empty[List[Byte]])
      val failing  = new FakeShim(0)
      val started  = new WebBackend(shim).start(
        Array[Byte](1),
        Backend.Callbacks(
          _ => sys.error("no event"),
          () => (),
          bytes => { val _ = received.updateAndGet(bytes.toList :: _) },
        ),
      )
      val _        = new WebBackend(failing)
        .start(Array[Byte](1), Backend.Callbacks(_ => (), () => (), _ => sys.error("the test of a failed answer")))
      shim.sendRequest(request)
      // An exception would end this test.
      failing.sendRequest(request)
      Result.all(List(started ==== Right(()), received.get ==== List(request.toList)))
    }

  def testStatuses: Property =
    for {
      status <- Gen.int(Range.linearFrom(0, -10, 10)).log("status")
    } yield {
      val expected = ShimStatus.toResult(status)("the reason")
      new WebBackend(new FakeShim(status)).apply(Array[Byte](1)) ==== expected
    }

  def testExceptions: Property =
    for {
      message <- Gen.string(Gen.alphaNum, Range.linear(1, 20)).log("message")
    } yield {
      def applied(error: => Int): Either[BackendError, Unit] =
        new WebBackend(new FakeShim(error)).apply(Array[Byte](1))
      Result.all(
        List(
          applied(js.special.`throw`(new js.TypeError(message))) ====
            Left(BackendError.UnexpectedException(s"TypeError: $message")),
          applied(sys.error(message)) ==== Left(BackendError.UnexpectedException(message)),
          applied(js.special.`throw`(new js.TypeError(message))).leftMap(_.message.contains(message)) ==== Left(true),
        )
      )
    }

  def testCallbackException: Result = {
    val shim    = new FakeShim(0)
    val started = startWith(shim, _ => sys.error("the test of an exception in the callback"))
    // An exception would end this test.
    shim.sendEvents(Array[Byte](1))
    started ==== Right(())
  }

  def testCallbacksNotAccepted: Result = {
    val shim = new FakeShim(5)
    Result.all(
      List(
        startWith(shim, _ => ()) ==== Left(BackendError.AlreadyStarted),
        shim.batches ==== List.empty,
      )
    )
  }

}

/** Plays the part of the module `gpui4s-shim-web`. Each function with a status gives `status`. */
final class FakeShim(status: => Int) extends ShimWebFunctions {
  private val received = new AtomicReference(List.empty[List[Byte]])
  private val callback = new AtomicReference(none[js.Function1[Uint8Array, Unit]])
  private val request  = new AtomicReference(none[js.Function1[Uint8Array, Unit]])

  private def record(bytes: Uint8Array): Int = {
    val _ = received.updateAndGet(new Int8Array(bytes.buffer, bytes.byteOffset, bytes.length).toList :: _)
    status
  }

  override def protocolVersion(): Int = 7

  override def setCallbacks(
    onEvent: js.Function1[Uint8Array, Unit],
    onRequest: js.Function1[Uint8Array, Unit],
  ): Int = {
    callback.set(onEvent.some)
    request.set(onRequest.some)
    status
  }

  override def start(config: Uint8Array): Int = record(config)

  override def applyBatch(batch: Uint8Array): Int = record(batch)

  override def lastError(): String = "the reason"

  private val files      = new AtomicReference(Map.empty[Double, BrowserFile])
  private val downloaded = new AtomicReference(List.empty[(String, String)])

  def addFiles(more: Map[Double, BrowserFile]): Unit = files.set(more)

  override def fileOf(id: Double): js.UndefOr[BrowserFile] =
    files.get.get(id).fold[js.UndefOr[BrowserFile]](js.undefined)(file => file)

  /** It fails when the status is not 0. */
  override def downloadFile(name: String, bytes: Uint8Array): Unit =
    if (status === 0) {
      val content = new String(new Int8Array(bytes.buffer, bytes.byteOffset, bytes.length).toArray, "UTF-8")
      val _       = downloaded.updateAndGet((name, content) :: _)
    } else {
      js.special.`throw`(new js.TypeError("no download"))
    }

  def downloads: List[(String, String)] = downloaded.get

  def batches: List[List[Byte]] = received.get.reverse

  def sendEvents(bytes: Array[Byte]): Unit = callback.get.foreach(_(toUint8Array(bytes)))

  def sendRequest(bytes: Array[Byte]): Unit = request.get.foreach(_(toUint8Array(bytes)))

  private def toUint8Array(bytes: Array[Byte]): Uint8Array =
    new Uint8Array(js.Array(bytes.toList.map(byte => (byte & 0xff).toShort)*))
}
