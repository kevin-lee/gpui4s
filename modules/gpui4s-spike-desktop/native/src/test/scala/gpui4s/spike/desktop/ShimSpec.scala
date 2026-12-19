package gpui4s.spike.desktop

import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.duration.*
import scala.scalanative.unsigned.*

/** The headless tests of the desktop spike. They link with the Rust shim that Cargo builds
  * with the feature `test-support`, and they need no display and no person.
  *
  * The shim opens the fixed element in a GPUI test window and simulates a click.
  * The callback into Scala is the same static function pointer that `main` gives to the shim.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object ShimSpec extends Properties {

  override def tests: List[Test] = List(
    example(
      "the GPUI test window works on a thread that is not the main thread of the process",
      testNotOnMainThread,
    ),
    example(
      "a click on the fixed element calls the Scala callback once, on the calling thread, inside the @blocking call",
      testClickOnElement,
    ),
    example("the callback allocates objects and runs a garbage collection inside the @blocking call", testGcInCallback),
    example("each click on the fixed element calls the Scala callback", testThreeClicks),
    example("a click outside the fixed element does not call the Scala callback", testClickOutsideElement),
    example(
      "a second thread runs garbage collections while this thread is inside the @blocking call",
      testSecondThread,
    ),
    example("an exception in the Scala callback does not go back into the shim", testExceptionInCallback),
    example("a Rust panic does not cross the boundary: the shim returns the status of a panic", testRustPanic),
    example("a point that is not finite is an invalid argument, and the callback does not run", testInvalidPoint),
  )

  /* The fixed element is at (40, 40) and its size is 240 x 120 (`rust/gpui4s-shim-core/src/lib.rs`).
   * So (160, 100) is its center, and (400, 250) is outside it.
   */
  private val OnElementX: Float      = 160f
  private val OnElementY: Float      = 100f
  private val OutsideElementX: Float = 400f
  private val OutsideElementY: Float = 250f

  /** The time that the shim waits before the click in [[testSecondThread]]. */
  private val Pause: FiniteDuration = 300.milliseconds

  /** With `@blocking`, the worker completes many more collections than this in [[Pause]].
    * Without `@blocking`, a collection waits for this thread, and the worker completes 1 or 2.
    */
  private val MinCollectionsInPause: Long = 5L

  private val NoPause: UInt = 0.toUInt

  /** Sets the state of the callback back, and gives the callback to the shim on this thread. */
  private def setCallbacks(): Either[ShimError, Unit] = {
    EventCallback.reset()
    ShimError.fromStatus(ShimC.setCallbacks(EventCallback.onEvent))
  }

  private def click(x: Float, y: Float, pause: UInt): Either[ShimError, Unit] =
    ShimError.fromStatus(ShimTestC.click(x, y, pause))

  /** With multithreading on, the Scala Native test runner calls a test on a thread of the global
    * `ExecutionContext`, and not on the main thread of the process. The test app of GPUI has its own
    * platform that does not use AppKit, so it does not need the main thread.
    */
  def testNotOnMainThread: Result = {
    val callbacks    = setCallbacks()
    val isMainThread = MacOsC.isMainThread()
    val clicked      = click(OnElementX, OnElementY, NoPause)
    Result.all(
      List(
        isMainThread ==== 0,
        callbacks ==== Right(()),
        clicked ==== Right(()),
        EventCallback.callCount ==== 1,
      )
    )
  }

  def testClickOnElement: Result = {
    val callbacks  = setCallbacks()
    val testThread = Thread.currentThread()
    val clicked    = click(OnElementX, OnElementY, NoPause)
    Result.all(
      List(
        callbacks ==== Right(()),
        clicked ==== Right(()),
        EventCallback.callCount ==== 1,
        EventCallback.lastCall.map(_.number) ==== Some(1),
        EventCallback.lastCall.map(_.threadId) ==== Some(testThread.threadId()),
        EventCallback.lastCall.map(_.threadName) ==== Some(testThread.getName),
        EventCallback.lastCall.map(_.batchLength) ==== Some(0L),
        EventCallback.lastFailure ==== None,
      )
    )
  }

  def testGcInCallback: Result = {
    val callbacks = setCallbacks()
    val clicked   = click(OnElementX, OnElementY, NoPause)
    Result.all(
      List(
        callbacks ==== Right(()),
        clicked ==== Right(()),
        EventCallback.lastCall.map(_.correctBytes) ==== Some(GcWork.TotalBytes),
        // This thread can still allocate and collect after the callback and the return from the shim.
        GcWork.allocateAndCollect() ==== GcWork.TotalBytes,
      )
    )
  }

  def testThreeClicks: Result = {
    val callbacks = setCallbacks()
    val clicks    = List.fill(3)(click(OnElementX, OnElementY, NoPause))
    Result.all(
      List(
        callbacks ==== Right(()),
        clicks ==== List.fill(3)(Right(())),
        EventCallback.callCount ==== 3,
        EventCallback.lastCall.map(_.number) ==== Some(3),
      )
    )
  }

  def testClickOutsideElement: Result = {
    val callbacks = setCallbacks()
    val clicked   = click(OutsideElementX, OutsideElementY, NoPause)
    Result.all(
      List(
        callbacks ==== Right(()),
        clicked ==== Right(()),
        EventCallback.callCount ==== 0,
        EventCallback.lastCall ==== None,
      )
    )
  }

  def testSecondThread: Result = {
    val callbacks             = setCallbacks()
    val worker                = GcWorker.start(GcWorker.Settings(1.millisecond, Long.MaxValue), _ => ())
    val workerStarted         = GcWorkerSpec.awaitCollections(worker, 1L)
    val collectionsAtCallback = new AtomicLong(-1L)
    EventCallback.setListener(_ => collectionsAtCallback.set(worker.collectionCount))

    val collectionsBefore = worker.collectionCount
    // The shim waits for `Pause` before the click. This thread is inside the @blocking call for that time.
    val clicked           = click(OnElementX, OnElementY, Pause.toMillis.toUInt)
    val inPause           = collectionsAtCallback.get() - collectionsBefore
    val aliveAfterCall    = worker.isAlive
    val _                 = worker.stop()

    Result.all(
      List(
        callbacks ==== Right(()),
        Result.assert(workerStarted).log("the worker did not complete 1 collection in 10 seconds"),
        clicked ==== Right(()),
        EventCallback.callCount ==== 1,
        EventCallback.lastCall.map(_.correctBytes) ==== Some(GcWork.TotalBytes),
        Result
          .assert(inPause >= MinCollectionsInPause)
          .log(
            s"The worker completed ${inPause.toString} collections while this thread was inside the shim. " +
              s"It must complete ${MinCollectionsInPause.toString} or more."
          ),
        Result.assert(aliveAfterCall).log("the worker thread must be alive after the call of the shim"),
        worker.incorrectRuns ==== 0L,
        Result.assert(!worker.isAlive).log("the worker thread must not be alive after stop"),
      )
    )
  }

  def testExceptionInCallback: Result = {
    val callbacks = setCallbacks()
    EventCallback.setListener(_ => sys.error("the listener fails"))
    val clicked   = click(OnElementX, OnElementY, NoPause)
    Result.all(
      List(
        callbacks ==== Right(()),
        clicked ==== Right(()),
        EventCallback.callCount ==== 1,
        EventCallback.lastFailure ==== Some("the listener fails"),
      )
    )
  }

  def testRustPanic: Result = {
    val status = ShimTestC.panic()
    Result.all(
      List(
        status ==== 1,
        ShimError.fromStatus(status) ==== Left(ShimError.Panicked),
        // The process continues: this thread can still call the shim.
        setCallbacks() ==== Right(()),
        click(OnElementX, OnElementY, NoPause) ==== Right(()),
        EventCallback.callCount ==== 1,
      )
    )
  }

  def testInvalidPoint: Result = {
    val callbacks = setCallbacks()
    val results   = List(
      click(Float.NaN, OnElementY, NoPause),
      click(OnElementX, Float.PositiveInfinity, NoPause),
    )
    Result.all(
      List(
        callbacks ==== Right(()),
        results ==== List.fill(2)(Left(ShimError.InvalidArgument)),
        EventCallback.callCount ==== 0,
      )
    )
  }

}
