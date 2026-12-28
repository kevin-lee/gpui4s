package gpui4s.core

import cats.Monoid
import cats.data.Chain

/** Work that the runtime starts after an update. It is data, so `update` stays a pure function.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class Cmd[F[*], Msg](actions: Chain[Cmd.Action[F, Msg]])
object Cmd {

  enum Action[F[*], Msg] {

    /** The runtime gives a failure to the error function of the app. */
    case Effect[F[*], Msg](run: () => F[Msg]) extends Action[F, Msg]

    /** `toMsg` makes a message from the result and from a failure. */
    case Attempt[F[*], A, Msg](run: () => F[A], toMsg: Either[Throwable, A] => Msg) extends Action[F, Msg]

    /** Ends the app. */
    case Quit[F[*], Msg]() extends Action[F, Msg]
  }

  def none[F[*], Msg]: Cmd[F, Msg] = Cmd(Chain.empty)

  /** Runs an effect that gives a message.
    * The parameter is by name, because `Id`, `Try` and `Future` start their work when the value is made.
    * So the work starts when the runtime runs the command, not when `update` makes it.
    */
  def effect[F[*], Msg](fa: => F[Msg]): Cmd[F, Msg] = Cmd(Chain.one(Action.Effect(() => fa)))

  /** Runs an effect, and makes a message from its result or its failure. */
  def attempt[F[*], A, Msg](fa: => F[A])(toMsg: Either[Throwable, A] => Msg): Cmd[F, Msg] =
    Cmd(Chain.one(Action.Attempt(() => fa, toMsg)))

  def quit[F[*], Msg]: Cmd[F, Msg] = Cmd(Chain.one(Action.Quit()))

  /** The actions of the left command start first. */
  given cmdMonoid[F[*], Msg]: Monoid[Cmd[F, Msg]] with {
    override def empty: Cmd[F, Msg] = Cmd.none

    override def combine(x: Cmd[F, Msg], y: Cmd[F, Msg]): Cmd[F, Msg] = Cmd(x.actions ++ y.actions)
  }

}
