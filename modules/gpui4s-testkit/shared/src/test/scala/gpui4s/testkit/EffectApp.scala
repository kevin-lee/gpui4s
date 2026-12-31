package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{ExecutionContext, Future}

/** An app with one button that starts a command. Its text shows the results in the order in which they arrive.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class EffectApp[F[*]] private (
  val backend: ReferenceBackend,
  allErrors: AtomicReference[List[RuntimeError]],
) {

  def errors: List[RuntimeError] = allErrors.get.reverse

  def click(): Unit = {
    val buttons = backend.tree.nodes.toList.collect {
      case (id, ReferenceNode.Div(_, listeners, _, _)) if listeners.contains(EventKind.Click) => id
    }
    backend.send(buttons.map(Event.Click(_, ClickSource.Mouse, Position(1.px, 1.px), Set.empty, ClickCount(1))))
  }

  def close(): Unit = backend.send(List(Event.WindowClosed(EffectApp.main)))

  def shown: String =
    backend
      .shape(EffectApp.main)
      .toList
      .flatMap(_.nodes)
      .collectFirst { case TreeShape.Node(_, TreeShape.Content.Text(content), _, _) => content }
      .getOrElse("no text")

  /** Handles each wake until the app has `count` results. It waits for the wakes, and it does not poll. */
  def awaitResults(count: Int)(using ExecutionContext): Future[Unit] = awaitResultsAndErrors(count, 0)

  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  def awaitResultsAndErrors(resultCount: Int, errorCount: Int)(using ExecutionContext): Future[Unit] =
    if (shown.split(",").count(_.nonEmpty) >= resultCount && errors.sizeIs >= errorCount) Future.unit
    else
      backend.nextWake.flatMap { _ =>
        val _ = backend.runWake()
        awaitResultsAndErrors(resultCount, errorCount)
      }
}
object EffectApp {

  private val main: WindowId = WindowId(1L)

  /** The message of the button. The results of the effects are not negative. */
  private val Start: Int = -1

  /** The model has the results, the last one first. */
  def program[F[*]](cmd: => Cmd[F, Int]): Program[F, List[Int], Int] =
    Program(
      init = (List.empty, Cmd.none),
      update = (msg, model) => if (msg === Start) (model, cmd) else (msg :: model, Cmd.none),
      view = model => div(text(model.reverse.mkString(",")), button("start").onClick(Start)),
      subscriptions = _ => Sub.none,
    )

  def open[F[*]: UnsafeRun](cmd: => Cmd[F, Int]): EffectApp[F] = {
    val backend = ReferenceBackend.create()
    val errors  = new AtomicReference(List.empty[RuntimeError])
    val _       = Runtime.start(
      program(cmd),
      WindowOptions("test", 300.px, 200.px),
      CloseQuestion.default,
      _ => List.empty,
      _ => List.empty,
      _ => List.empty,
      backend
    ) { error =>
      val _ = errors.updateAndGet(error :: _)
    }
    backend.send(List(Event.WindowOpened(main)))
    new EffectApp(backend, errors)
  }
}
