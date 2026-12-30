package gpui4s.benchmark

import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec

/** The time of one run in microseconds.
  *
  * @param repeats how many runs each sample has. The time of a sample is divided by it
  */
final case class Timing(median: Double, min: Double, p95: Double, samples: Int, repeats: Int)

/** Measures how long a function takes.
  *
  * First it runs the function for some time, so that a just-in-time compiler is ready and the heap has its size. Then it
  * takes samples. A sample repeats a short function, because the clock is not exact enough for one run. The median does
  * not change when the garbage collector or another process stops a few samples. `p95` shows them.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object Measure {

  private val WarmUpNanos: Long = 400000000L
  private val SampleNanos: Long = 1000000L
  private val Samples: Int      = 200

  /** For work that needs many milliseconds. */
  private val FewSamples: Int = 30

  /** It keeps the last result, so that the compiler cannot remove the work. */
  private val last: AtomicReference[Any] = new AtomicReference(())

  def run[A](f: () => A): Timing = take(f, Samples)

  def runSlow[A](f: () => A): Timing = take(f, FewSamples)

  private def take[A](f: () => A, samples: Int): Timing = {
    val once                     = warmUp(f)
    val repeats                  = math.max(1L, SampleNanos / math.max(1L, once)).toInt
    val times                    = List.fill(samples)(sample(f, repeats).toDouble / repeats.toDouble / 1000.0).sorted
    def at(part: Double): Double = times.drop((part * samples.toDouble).toInt).headOption.getOrElse(0.0)
    Timing(at(0.5), at(0.0), at(0.95), samples, repeats)
  }

  /** The time of one run in nanoseconds, from the second half of the warm-up. */
  private def warmUp[A](f: () => A): Long = {
    val _     = runFor(f, System.nanoTime(), WarmUpNanos / 2L, 0L)
    val start = System.nanoTime()
    val runs  = runFor(f, start, WarmUpNanos / 2L, 0L)
    (System.nanoTime() - start) / runs
  }

  @tailrec
  private def runFor[A](f: () => A, start: Long, nanos: Long, runs: Long): Long = {
    last.set(f())
    if (System.nanoTime() - start < nanos) runFor(f, start, nanos, runs + 1L) else runs + 1L
  }

  private def sample[A](f: () => A, repeats: Int): Long = {
    val start = System.nanoTime()
    repeat(f, repeats)
    System.nanoTime() - start
  }

  @tailrec
  private def repeat[A](f: () => A, times: Int): Unit =
    if (times > 0) {
      last.set(f())
      repeat(f, times - 1)
    } else {
      ()
    }

}
