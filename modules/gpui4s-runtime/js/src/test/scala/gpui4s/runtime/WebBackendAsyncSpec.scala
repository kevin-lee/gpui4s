package gpui4s.runtime

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.scalajs.concurrent.JSExecutionContext
import scala.scalajs.js

/** The wake and the load of the shim, which end after the call.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
class WebBackendAsyncSpec extends munit.FunSuite {

  private given executionContext: ExecutionContext = JSExecutionContext.queue

  /** All microtasks that wait now are done after it. */
  private def nextTask: Future[Unit] = {
    val done = Promise[Unit]()
    val _    = js.timers.setTimeout(0)(done.success(()))
    done.future
  }

  private def started(onWake: () => Unit): WebBackend = {
    val backend = new WebBackend(new FakeShim(0))
    assertEquals(backend.start(Array[Byte](1), Backend.Callbacks(_ => (), onWake, _ => ())), Right(()))
    backend
  }

  test("several wakes give 1 call of onWake, which comes after the last of them") {
    val calls   = new AtomicInteger(0)
    val backend = started { () =>
      val _ = calls.incrementAndGet()
    }
    (1 to 3).foreach(_ => backend.wake())
    assertEquals(calls.get, 0)
    nextTask.map(_ => assertEquals(calls.get, 1))
  }

  test("a wake from inside onWake gives one more call") {
    val calls                    = new AtomicInteger(0)
    lazy val backend: WebBackend = started(() => if (calls.incrementAndGet() < 3) backend.wake() else ())
    backend.wake()
    nextTask.map(_ => assertEquals(calls.get, 3))
  }

  test("after an exception of onWake, the next wake works") {
    val calls   = new AtomicInteger(0)
    val backend =
      started(() => if (calls.incrementAndGet() < 2) sys.error("the test of an exception in the callback") else ())
    backend.wake()
    nextTask.flatMap { _ =>
      backend.wake()
      nextTask.map(_ => assertEquals(calls.get, 2))
    }
  }

  test("a wake before the start does nothing, and does not stop later wakes") {
    val calls   = new AtomicInteger(0)
    val backend = new WebBackend(new FakeShim(0))
    backend.wake()
    val _       =
      backend.start(Array[Byte](1), Backend.Callbacks(_ => (), () => { val _ = calls.incrementAndGet() }, _ => ()))
    nextTask.flatMap { _ =>
      assertEquals(calls.get, 0)
      backend.wake()
      nextTask.map(_ => assertEquals(calls.get, 1))
    }
  }

  test("a start with an error gets no wake") {
    val calls   = new AtomicInteger(0)
    val backend = new WebBackend(new FakeShim(6))
    val _       =
      backend.start(Array[Byte](1), Backend.Callbacks(_ => (), () => { val _ = calls.incrementAndGet() }, _ => ()))
    backend.wake()
    nextTask.map(_ => assertEquals(calls.get, 0))
  }

  test("load gives a backend when the module is loaded") {
    WebBackend
      .loadWith(js.Promise.resolve[js.Any](js.undefined), new FakeShim(0))
      .map(loaded => assertEquals(loaded.map(_.protocolVersion), Right(7)))
  }

  test("load gives a typed error when the browser cannot load the module") {
    WebBackend
      .loadWith(js.Promise.reject(new js.TypeError("no file")), new FakeShim(0))
      .map(loaded => assertEquals(loaded.map(_ => ()), Left(BackendError.NotLoaded("TypeError: no file"))))
  }

}
