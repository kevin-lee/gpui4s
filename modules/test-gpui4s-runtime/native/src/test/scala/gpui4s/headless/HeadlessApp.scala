package gpui4s.headless

import cats.syntax.all.*
import gpui4s.protocol.{EventKind, NodeId}
import gpui4s.runtime.{BackendError, NativeBackend, StartError, UnsafeRun}
import gpui4s.testkit.ReferenceNode
import gpui4s.ui.AppEntry

import java.nio.charset.StandardCharsets
import scala.annotation.tailrec
import scala.scalanative.unsigned.*

/** An app that runs in a GPUI test window. The functions do what a person does, and read what the window shows.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class HeadlessApp private (val started: Either[StartError, Unit], backend: HeadlessBackend) {

  /** Clicks the center of the button with this label. */
  def click(label: String): Either[BackendError, Unit] =
    button(label).toRight(BackendError.InvalidArgument).flatMap(clickNode(_))

  def clickNode(node: NodeId): Either[BackendError, Unit] =
    HeadlessBackend.result(ShimTestC.click(node.value))

  /** The first node that listens to clicks and has a text with this label. */
  def button(label: String): Option[NodeId] = {
    val nodes = backend.referenceTree.nodes
    nodes
      .toList
      .collect {
        case (id, ReferenceNode.Div(_, listeners, children))
             if listeners.contains(EventKind.Click) &&
               children.exists(nodes.get(_).contains(ReferenceNode.Text(label))) =>
          id
      }
      .minByOption(_.value)
  }

  /** The texts of the last frame, from the root down. */
  def drawnTexts: List[String] = HeadlessBackend.drawnTexts

  /** The number of times that the shim called `onWake`. */
  def wakeCount: Int = ShimTestC.wakeCount().toInt

  /** Waits inside the shim, as a real app does between 2 events, until the window shows the texts.
    * It gives `false` when no wake changes them in 10 seconds.
    */
  @tailrec
  final def awaitTexts(expected: List[String]): Boolean =
    if (drawnTexts === expected) true
    else if (ShimTestC.waitForWakes((wakeCount + 1).toUInt, 10000.toUInt) === 0) awaitTexts(expected)
    else drawnTexts === expected

  def title: String = NativeBackend.readText(ShimTestC.title(_, _))

  /** Clicks the close button. It gives an error when the window stays open. */
  def closeWindow(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.closeWindow())

  /** The message of the question that is open. */
  def question: Option[String] = Option(NativeBackend.readText(ShimTestC.question(_, _))).filter(_.nonEmpty)

  /** Selects a button of the question. */
  def answer(label: String): Either[BackendError, Unit] =
    HeadlessBackend.result(NativeBackend.withBytes(label.getBytes(StandardCharsets.UTF_8))(ShimTestC.answer(_, _)))

  /** Quits as a person does from the Dock. It gives an error when the app stays open. */
  def dockQuit(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.dockQuit())

  /** Waits inside the shim until the app ended. It gives `false` when no wake ends it in 10 seconds. */
  @tailrec
  final def awaitEnd(): Boolean =
    if (hasEnded) true
    else if (ShimTestC.waitForWakes((wakeCount + 1).toUInt, 10000.toUInt) === 0) awaitEnd()
    else hasEnded

  /** Ends the app as GPUI does before the process ends. */
  def quitProcess(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.quit())

  /** If the shim asked the front end to end the event loop. */
  def hasEnded: Boolean = ShimTestC.hasEnded() === 1

  /** The retained tree of the shim is equal to the reference tree. */
  def treesAgree: Boolean = HeadlessBackend.shimTree === HeadlessBackend.treeOf(backend.referenceTree)
}
object HeadlessApp {

  /** Starts the app, runs the test, and ends the app. */
  def run[F[*]: UnsafeRun, Model, Msg, A](entry: AppEntry[F, Model, Msg])(test: HeadlessApp => A): A = {
    val backend = HeadlessBackend.create()
    val started = entry.runWith(backend)
    try test(new HeadlessApp(started, backend))
    finally {
      val _ = ShimTestC.end()
    }
  }
}
