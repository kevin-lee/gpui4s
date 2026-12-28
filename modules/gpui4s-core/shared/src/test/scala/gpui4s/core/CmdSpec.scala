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
    example("a command does not start its effect when it is made", testByName),
  )

  /** Two actions are equal only when they are the same action, because functions cannot be compared. */
  private def genCmd: Gen[Cmd[Id, Int]] =
    Gen
      .list(
        Gen.choice1(
          Gen.int(Range.linear(0, 100)).map(n => Cmd.effect[Id, Int](n)),
          Gen.int(Range.linear(0, 100)).map(n => Cmd.attempt[Id, Int, Int](n)(_.getOrElse(0))),
          Gen.constant(Cmd.quit[Id, Int]),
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

  def testByName: Result = {
    val count                       = new AtomicInteger(0)
    val cmd: Cmd[Try, Int]          = Cmd.effect(Try(count.incrementAndGet()))
    val attempted: Cmd[Try, Int]    = Cmd.attempt(Try(count.incrementAndGet()))(_.getOrElse(0))
    val before                      = count.get
    val results: Chain[Option[Int]] = (cmd |+| attempted).actions.map {
      case Cmd.Action.Effect(run) => run().toOption
      case Cmd.Action.Attempt(run, toMsg) => toMsg(run().toEither).some
      case Cmd.Action.Quit() => none
    }
    Result.all(List(before ==== 0, results.toList ==== List(Some(1), Some(2))))
  }

}
