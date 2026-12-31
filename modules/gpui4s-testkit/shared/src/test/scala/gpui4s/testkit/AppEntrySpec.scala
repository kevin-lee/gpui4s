package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.PlatformFeature
import gpui4s.protocol.*
import gpui4s.runtime.*
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** Runs an [[gpui4s.ui.AppEntry]] with the reference backend.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object AppEntrySpec extends Properties {

  override def tests: List[Test] = List(
    example("the app runs with its window and its program", testRun),
    example("onError gets a problem after the start", testOnError),
    example("onStartError gets the reason of a failed start", testOnStartError),
    example("onStartError gets the reason when the backend did not load", testNotLoaded),
    example("an exception in onStartError does not leave the start", testOnStartErrorFails),
    example("the reason of StartFailed comes before the error of the backend", testStartFailed),
  )

  private enum Seen {
    case OfError(error: RuntimeError)
    case OfStart(error: StartError)
  }

  final private class App(seen: AtomicReference[List[Seen]]) extends AppEntry[Id, Counter.Model, Counter.Msg] {
    override def window: WindowOptions                            = WindowOptions.titled("app")
    override def program: Program[Id, Counter.Model, Counter.Msg] = Counter.program
    override def onError(error: RuntimeError): Unit               = add(Seen.OfError(error))
    override def onStartError(error: StartError): Unit            = add(Seen.OfStart(error))

    private def add(next: Seen): Unit = {
      val _ = seen.updateAndGet(next :: _)
    }
  }

  /** A backend that sends the events during the start and then returns the result. */
  final private class FailingBackend(events: List[Event], result: Either[BackendError, Unit]) extends Backend {
    override def missing: Set[PlatformFeature] = Set.empty

    override def protocolVersion: Int = ProtocolVersion.Current

    override def start(config: Array[Byte], callbacks: Backend.Callbacks): Either[BackendError, Unit] = {
      callbacks.onEvent(EventCodec.encode(events))
      result
    }

    override def apply(batch: Array[Byte]): Either[BackendError, Unit] = ().asRight

    override def wake(): Unit = ()

    override def files: FileAccess = ReferenceBackend.create().files
  }

  private def newSeen: AtomicReference[List[Seen]] = new AtomicReference(List.empty[Seen])

  def testRun: Result = {
    val seen    = newSeen
    val backend = ReferenceBackend.create()
    val started = new App(seen).runWith(backend)
    Result.all(
      List(
        started ==== Right(()),
        backend.tree.windows.values.toList.map(window => (window.title, window.width, window.height)) ====
          List(("app", 900.px, 750.px)),
        seen.get ==== List.empty,
      )
    )
  }

  def testOnError: Result = {
    val seen    = newSeen
    val backend = ReferenceBackend.create()
    val _       = new App(seen).runWith(backend)
    backend.send(List(Event.WindowOpened(WindowId(9L))))
    seen.get ==== List(Seen.OfError(RuntimeError.UnknownWindow(WindowId(9L))))
  }

  def testOnStartError: Result = {
    val seen    = newSeen
    val started = new App(seen).runWith(new FailingBackend(List.empty, BackendError.Panicked.asLeft))
    val error   = StartError.BackendFailed(BackendError.Panicked)
    Result.all(List(started ==== Left(error), seen.get ==== List(Seen.OfStart(error))))
  }

  def testNotLoaded: Result = {
    val seen    = newSeen
    val started = new App(seen).runWithLoaded(BackendError.NotLoaded("no file").asLeft)
    val error   = StartError.BackendFailed(BackendError.NotLoaded("no file"))
    Result.all(List(started ==== Left(error), seen.get ==== List(Seen.OfStart(error))))
  }

  def testOnStartErrorFails: Result = {
    val app = new AppEntry[Id, Counter.Model, Counter.Msg] {
      override def window: WindowOptions                            = WindowOptions.titled("app")
      override def program: Program[Id, Counter.Model, Counter.Msg] = Counter.program
      override def onStartError(error: StartError): Unit            = sys.error("the hook fails")
    }
    app.runWith(new FailingBackend(List.empty, BackendError.Panicked.asLeft)) ====
      Left(StartError.BackendFailed(BackendError.Panicked))
  }

  /** The shim sends the event with the reason, and then returns the status of a window that did not open. */
  def testStartFailed: Result = {
    val seen    = newSeen
    val failure = StartFailure.WindowNotOpened(WindowId(1L), "no display")
    val backend = new FailingBackend(List(Event.StartFailed(failure)), BackendError.WindowNotOpened.asLeft)
    val started = new App(seen).runWith(backend)
    Result.all(
      List(
        started ==== Left(StartError.StartFailed(failure)),
        seen.get.reverse ==== List(
          Seen.OfError(RuntimeError.StartFailed(failure)),
          Seen.OfStart(StartError.StartFailed(failure)),
        ),
      )
    )
  }

}
