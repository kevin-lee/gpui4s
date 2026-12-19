package gpui4s.spike.desktop

import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import scala.annotation.tailrec
import scala.concurrent.duration.*

/** @author Kevin Lee
  * @since 2026-12-20
  */
object GcWorkerSpec extends Properties {

  override def tests: List[Test] = List(
    example("allocateAndCollect: each byte has its value after the garbage collection", testAllocateAndCollect),
    example("a worker runs collections on its own thread until stop", testWorkerRunsUntilStop),
    example("a worker tells its progress after each `progressEvery` collections", testWorkerProgress),
  )

  /** Waits until the worker has completed `atLeast` collections, for 10 seconds at most. */
  def awaitCollections(worker: GcWorker, atLeast: Long): Boolean = {
    val deadline = System.nanoTime() + 10.seconds.toNanos

    @tailrec
    def loop(): Boolean =
      if (worker.collectionCount >= atLeast) {
        true
      } else if (System.nanoTime() >= deadline) {
        false
      } else {
        LockSupport.parkNanos(1.millisecond.toNanos)
        loop()
      }

    loop()
  }

  def testAllocateAndCollect: Result =
    Result.all(
      List(
        GcWork.TotalBytes ==== 262144L,
        GcWork.allocateAndCollect() ==== GcWork.TotalBytes,
      )
    )

  def testWorkerRunsUntilStop: Result = {
    val worker        = GcWorker.start(GcWorker.Settings(1.millisecond, Long.MaxValue), _ => ())
    val reachedThree  = awaitCollections(worker, 3L)
    val aliveInTheRun = worker.isAlive
    val total         = worker.stop()
    Result.all(
      List(
        Result.assert(reachedThree).log("the worker did not complete 3 collections in 10 seconds"),
        Result.assert(aliveInTheRun).log("the worker thread must be alive before stop"),
        Result
          .assert(total >= 3L)
          .log(s"stop must return the number of collections, but it returned ${total.toString}"),
        worker.collectionCount ==== total,
        worker.incorrectRuns ==== 0L,
        Result.assert(!worker.isAlive).log("the worker thread must not be alive after stop"),
      )
    )
  }

  def testWorkerProgress: Result = {
    val progressCalls = new AtomicLong(0L)
    val lastProgress  = new AtomicLong(0L)
    val worker        = GcWorker.start(
      GcWorker.Settings(1.millisecond, 2L),
      count => {
        lastProgress.set(count)
        val _ = progressCalls.incrementAndGet()
      },
    )
    val reachedFour   = awaitCollections(worker, 4L)
    val total         = worker.stop()
    Result.all(
      List(
        Result.assert(reachedFour).log("the worker did not complete 4 collections in 10 seconds"),
        progressCalls.get() ==== (total / 2L),
        lastProgress.get() ==== (total - (total % 2L)),
      )
    )
  }

}
