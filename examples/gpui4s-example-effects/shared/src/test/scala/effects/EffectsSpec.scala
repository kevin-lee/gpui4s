package effects

import cats.Id
import effects.Effects.*
import gpui4s.core.Cmd
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object EffectsSpec extends Properties {

  override def tests: List[Test] = List(
    example("Load starts the work one time while it runs", testLoad),
    property("Done shows the result or the reason of the failure", testDone),
    example("Save starts work that asks before a close, one time while it runs", testSave),
    property("SaveDone shows the end of the work or the reason of the failure", testSaveDone),
    example("Quit gives Cmd.quit", testQuit),
    property("Click changes only the number of clicks", testClick),
  )

  private def next(msg: Msg, model: Model): (Model, Long) = {
    val (after, cmd) = update(msg, model)
    (after, cmd.actions.length)
  }

  private def update(msg: Msg, model: Model): (Model, Cmd[Id, Msg]) =
    Effects.update[Id](_ => "text", _ => ())(msg, model)

  def testSave: Result = {
    val (saving, cmd) = update(Msg.Save(Work.Succeeds), initial)
    val asks          = cmd.actions.toList.map {
      case Cmd.Action.Attempt(_, _, onClose) => Some(onClose)
      case Cmd.Action.Effect(_, _) | Cmd.Action.Focus(_) | Cmd.Action.BringToFront(_) | Cmd.Action.Quit() |
           Cmd.Action.QuitNow() | Cmd.Action.ReadClipboard(_) | Cmd.Action.WriteClipboard(_) |
           Cmd.Action.OpenFiles(_, _) | Cmd.Action.OpenFolders(_, _) | Cmd.Action.ChooseSavePath(_, _) |
           Cmd.Action.ReadFile(_, _, _) | Cmd.Action.SaveFile(_, _, _, _) | Cmd.Action.WriteFile(_, _, _, _) =>
        None
    }
    Result.all(
      List(
        saving ==== initial.copy(save = Save.Saving),
        asks ==== List(Some(Cmd.OnClose.Ask)),
        next(Msg.Save(Work.Fails), saving) ==== ((saving, 0L)),
      )
    )
  }

  def testSaveDone: Property =
    for {
      reason <- Gen.string(Gen.alphaNum, Range.linear(0, 10)).log("reason")
    } yield {
      val saving = initial.copy(save = Save.Saving)
      Result.all(
        List(
          next(Msg.SaveDone(Right(())), saving) ==== ((initial.copy(save = Save.Saved), 0L)),
          next(Msg.SaveDone(Left(new RuntimeException(reason))), saving) ====
            ((initial.copy(save = Save.Failed(reason)), 0L)),
        )
      )
    }

  def testQuit: Result = {
    val (after, cmd) = update(Msg.Quit, initial)
    Result.all(List(after ==== initial, cmd ==== Cmd.quit[Id, Msg]))
  }

  def testLoad: Result = {
    val (loading, started) = next(Msg.Load(Work.Succeeds), initial)
    Result.all(
      List(
        (loading, started) ==== ((Model(Status.Loading, Save.NotSaved, 0), 1L)),
        next(Msg.Load(Work.Fails), loading) ==== ((loading, 0L)),
      )
    )
  }

  def testDone: Property =
    for {
      text <- Gen.string(Gen.alphaNum, Range.linear(0, 10)).log("text")
    } yield {
      val loading = Model(Status.Loading, Save.NotSaved, 3)
      Result.all(
        List(
          next(Msg.Done(Right(text)), loading) ==== ((Model(Status.Loaded(text), Save.NotSaved, 3), 0L)),
          next(Msg.Done(Left(new RuntimeException(text))), loading) ==== ((
            Model(Status.Failed(text), Save.NotSaved, 3),
            0L
          )),
        )
      )
    }

  def testClick: Property =
    for {
      clicks <- Gen.int(Range.linear(0, 1000)).log("clicks")
    } yield next(Msg.Click, Model(Status.Loading, Save.NotSaved, clicks)) ==== ((
      Model(Status.Loading, Save.NotSaved, clicks + 1),
      0L
    ))

}
