package app

import cats.Id
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

object CounterSpec extends Properties {

  override def tests: List[Test] = List(
    property("an increment adds 1", testIncrement),
    example("the test program has the app, so it links with the library", testApp),
  )

  def testIncrement: Property =
    for {
      count <- Gen.int(Range.linearFrom(0, -1000, 1000)).log("count")
    } yield {
      val (model, _) = Counter.update[Id](Counter.Msg.Increment, Counter.Model(count))
      model ==== Counter.Model(count + 1)
    }

  /** A reference to `main` makes the functions of the library reachable. The test does not open a window. */
  def testApp: Result = {
    val main: Array[String] => Unit = CounterApp.main(_)
    Result.assert(Option(main).nonEmpty)
  }

}
