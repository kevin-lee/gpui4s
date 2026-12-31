package gpui4s.core

import cats.Id
import cats.data.Chain
import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicInteger
import scala.util.Try

/** @author Kevin Lee
  * @since 2026-12-29
  */
object CmdSpec extends Properties {

  override def tests: List[Test] = List(
    property("Monoid[Cmd]: none is the identity on both sides", testIdentity),
    property("Monoid[Cmd]: combine is associative", testAssociativity),
    property("Monoid[Cmd]: combine keeps the order of the actions", testOrder),
    property("askBeforeClose marks each effect, and changes nothing else", testAskBeforeClose),
    example("a command does not start its effect when it is made", testByName),
  )

  private val file: PickedFile = PickedFile(FilePlace.Path(FilePath("/a")), 3.mb, FileKind.File)

  /** Two actions are equal only when they are the same action, because functions cannot be compared. */
  private def genCmd: Gen[Cmd[Id, Int]] =
    Gen
      .list(
        Gen.choice1(
          Gen.int(Range.linear(0, 100)).map(n => Cmd.effect[Id, Int](n)),
          Gen.int(Range.linear(0, 100)).map(n => Cmd.attempt[Id, Int, Int](n)(_.getOrElse(0))),
          Gen.constant(Cmd.focus[Id, Int](FocusHandle(Key("a")))),
          Gen.constant(Cmd.readClipboard[Id, Int](_ => 1)),
          Gen.constant(Cmd.writeClipboard[Id, Int]("copied")),
          Gen.constant(Cmd.openFiles[Id, Int](OpenOptions.many)(_ => 1)),
          Gen.constant(Cmd.openFolders[Id, Int](OpenOptions.one.button("Select"))(_ => 1)),
          Gen.constant(Cmd.chooseSavePath[Id, Int](SaveOptions.named("한글.txt"))(_ => 1)),
          Gen.constant(Cmd.readFile[Id, Int](file)(_ => 1)),
          Gen.constant(Cmd.readFilePart[Id, Int](file, 1.mb, 2.mb)(_ => 1)),
          Gen.constant(Cmd.saveFile[Id, Int](SaveOptions.default, FileContent.ofText("a"))(_ => 1)),
          Gen.constant(
            Cmd[Id, Int](
              Chain.one(Cmd.Action.WriteFile(FilePath("/b"), FileContent.ofText("b"), _ => 1, Cmd.OnClose.Ignore))
            )
          ),
          Gen.constant(Cmd.quit[Id, Int]),
          Gen.constant(Cmd.quitNow[Id, Int]),
        ),
        Range.linear(0, 5),
      )
      .map(_.combineAll)

  def testIdentity: Property =
    for {
      cmd <- genCmd.log("cmd")
    } yield Result.all(List((cmd |+| Cmd.none) ==== cmd, (Cmd.none[Id, Int] |+| cmd) ==== cmd))

  def testAssociativity: Property =
    for {
      a <- genCmd.log("a")
      b <- genCmd.log("b")
      c <- genCmd.log("c")
    } yield ((a |+| b) |+| c) ==== (a |+| (b |+| c))

  def testOrder: Property =
    for {
      a <- genCmd.log("a")
      b <- genCmd.log("b")
    } yield (a |+| b).actions.toList ==== (a.actions.toList ++ b.actions.toList)

  /** The kind of each action, and what a close does while it runs. */
  private def kinds(cmd: Cmd[Id, Int]): List[(String, Option[Cmd.OnClose])] = cmd.actions.toList.map {
    case Cmd.Action.Effect(_, onClose) => ("effect", onClose.some)
    case Cmd.Action.Attempt(_, _, onClose) => ("attempt", onClose.some)
    case Cmd.Action.Focus(handle) => (s"focus ${handle.key.show}", none)
    case Cmd.Action.ReadClipboard(_) => ("readClipboard", none)
    case Cmd.Action.WriteClipboard(text) => (s"writeClipboard $text", none)
    case Cmd.Action.OpenFiles(options, _) => (s"openFiles ${options.show}", none)
    case Cmd.Action.OpenFolders(options, _) => (s"openFolders ${options.show}", none)
    case Cmd.Action.ChooseSavePath(options, _) => (s"chooseSavePath ${options.show}", none)
    case Cmd.Action.ReadFile(file, range, _) => (s"readFile ${file.show} ${range.show}", none)
    case Cmd.Action.SaveFile(options, content, _, onClose) =>
      (s"saveFile ${options.show} ${content.text}", onClose.some)
    case Cmd.Action.WriteFile(path, content, _, onClose) => (s"writeFile ${path.show} ${content.text}", onClose.some)
    case Cmd.Action.Quit() => ("quit", none)
    case Cmd.Action.BringToFront(window) => (window.show, none)
    case Cmd.Action.QuitNow() => ("quitNow", none)
  }

  def testAskBeforeClose: Property =
    for {
      cmd <- genCmd.log("cmd")
    } yield {
      val before = kinds(cmd)
      val marked = kinds(cmd.askBeforeClose)
      Result.all(
        List(
          Result.assert(before.forall { case (_, onClose) => onClose.forall(_ === Cmd.OnClose.Ignore) }),
          marked ==== before.map { case (kind, onClose) => (kind, onClose.as(Cmd.OnClose.Ask)) },
        )
      )
    }

  def testByName: Result = {
    val count                       = new AtomicInteger(0)
    val cmd: Cmd[Try, Int]          = Cmd.effect(Try(count.incrementAndGet()))
    val attempted: Cmd[Try, Int]    = Cmd.attempt(Try(count.incrementAndGet()))(_.getOrElse(0))
    val before                      = count.get
    val results: Chain[Option[Int]] = (cmd |+| attempted).actions.map {
      case Cmd.Action.Effect(run, _) => run().toOption
      case Cmd.Action.Attempt(run, toMsg, _) => toMsg(run().toEither).some
      case Cmd.Action.Focus(_) | Cmd.Action.BringToFront(_) | Cmd.Action.Quit() | Cmd.Action.QuitNow() |
           Cmd.Action.ReadClipboard(_) | Cmd.Action.WriteClipboard(_) | Cmd.Action.OpenFiles(_, _) |
           Cmd.Action.OpenFolders(_, _) | Cmd.Action.ChooseSavePath(_, _) | Cmd.Action.ReadFile(_, _, _) |
           Cmd.Action.SaveFile(_, _, _, _) | Cmd.Action.WriteFile(_, _, _, _) =>
        none
    }
    Result.all(List(before ==== 0, results.toList ==== List(Some(1), Some(2))))
  }

}
