package gpui4s.spike.desktop

import cats.syntax.all.*

import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}
import java.util.concurrent.locks.LockSupport
import scala.annotation.tailrec
import scala.concurrent.duration.FiniteDuration

/** A second Scala thread that runs [[GcWork.allocateAndCollect]] again and again until [[stop]].
  *
  * The spike uses it to show that a garbage collection on another thread works
  * while the User Interface (UI) thread is inside the `@blocking` call of the shim.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
final class GcWorker private (
  thread: Thread,
  running: AtomicBoolean,
  collections: AtomicLong,
  incorrect: AtomicLong,
) {

  /** The number of garbage collections that the thread completed. */
  def collectionCount: Long = collections.get()

  /** The number of collections after which a live object did not have its value. It must be 0. */
  def incorrectRuns: Long = incorrect.get()

  def isAlive: Boolean = thread.isAlive

  /** Stops the thread and waits for its end.
    *
    * @return the number of garbage collections that the thread completed.
    */
  def stop(): Long = {
    running.set(false)
    thread.join()
    collections.get()
  }

}
object GcWorker {

  /** @param pause the time that the thread waits after each collection
    * @param progressEvery the thread calls `onProgress` after each `progressEvery` collections
    */
  final case class Settings(pause: FiniteDuration, progressEvery: Long)

  /** Starts the thread. `onProgress` gets the number of completed collections, on the worker thread. */
  def start(settings: Settings, onProgress: Long => Unit): GcWorker = {
    val running     = new AtomicBoolean(true)
    val collections = new AtomicLong(0L)
    val incorrect   = new AtomicLong(0L)
    val thread      = new Thread(
      () => run(settings, onProgress, running, collections, incorrect),
      "g4s-gc-worker",
    )
    thread.setDaemon(true)
    thread.start()
    new GcWorker(thread, running, collections, incorrect)
  }

  @tailrec
  private def run(
    settings: Settings,
    onProgress: Long => Unit,
    running: AtomicBoolean,
    collections: AtomicLong,
    incorrect: AtomicLong,
  ): Unit =
    if (running.get()) {
      if (GcWork.allocateAndCollect() === GcWork.TotalBytes) {
        ()
      } else {
        val _ = incorrect.incrementAndGet()
      }
      val count = collections.incrementAndGet()
      if (count % settings.progressEvery === 0L) onProgress(count) else ()
      LockSupport.parkNanos(settings.pause.toNanos)
      run(settings, onProgress, running, collections, incorrect)
    } else {
      ()
    }

}
