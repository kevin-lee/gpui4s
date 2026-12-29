package gpui4s.headless

import cats.syntax.all.*
import gpui4s.protocol.{EventKind, NodeId}
import gpui4s.runtime.{BackendError, NativeBackend, StartError, UnsafeRun}
import gpui4s.testkit.ReferenceNode
import gpui4s.ui.AppEntry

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
    button(label).toRight(BackendError.InvalidArgument).flatMap(clickNode(_, 0))

  def clickNode(node: NodeId, pauseMillis: Int): Either[BackendError, Unit] =
    HeadlessBackend.result(ShimTestC.click(node.value, pauseMillis.toUInt))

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

  def closeWindow(): Either[BackendError, Unit] = HeadlessBackend.result(ShimTestC.closeWindow())

  /** Quits as a person does from the Dock. */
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
