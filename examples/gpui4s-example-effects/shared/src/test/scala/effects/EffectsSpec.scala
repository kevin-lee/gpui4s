package effects

import cats.Id
import effects.Effects.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object EffectsSpec extends Properties {

  override def tests: List[Test] = List(
    example("Load starts the work one time while it runs", testLoad),
    property("Done shows the result or the reason of the failure", testDone),
    property("Click changes only the number of clicks", testClick),
  )

  private def next(msg: Msg, model: Model): (Model, Long) = {
    val (after, cmd) = Effects.update[Id](_ => "text")(msg, model)
    (after, cmd.actions.length)
  }

  def testLoad: Result = {
    val (loading, started) = next(Msg.Load(Work.Succeeds), initial)
    Result.all(
      List(
        (loading, started) ==== ((Model(Status.Loading, 0), 1L)),
        next(Msg.Load(Work.Fails), loading) ==== ((loading, 0L)),
      )
    )
  }

  def testDone: Property =
    for {
      text <- Gen.string(Gen.alphaNum, Range.linear(0, 10)).log("text")
    } yield {
      val loading = Model(Status.Loading, 3)
      Result.all(
        List(
          next(Msg.Done(Right(text)), loading) ==== ((Model(Status.Loaded(text), 3), 0L)),
          next(Msg.Done(Left(new RuntimeException(text))), loading) ==== ((Model(Status.Failed(text), 3), 0L)),
        )
      )
    }

  def testClick: Property =
    for {
      clicks <- Gen.int(Range.linear(0, 1000)).log("clicks")
    } yield next(Msg.Click, Model(Status.Loading, clicks)) ==== ((Model(Status.Loading, clicks + 1), 0L))

}
