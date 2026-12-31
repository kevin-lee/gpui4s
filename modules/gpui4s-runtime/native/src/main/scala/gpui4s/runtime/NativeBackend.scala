package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.PlatformFeature

import java.nio.charset.StandardCharsets
import scala.scalanative.libc.string.memcpy
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** The backend for the desktop. It calls the Rust shim, which draws with GPUI.
  *
  * @param run starts the shim with the first batch: `g4s_run`, or a function that needs no display in a test
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class NativeBackend private[gpui4s] (run: (Ptr[Byte], CSize) => CInt) extends Backend {

  override def missing: Set[PlatformFeature] = Set.empty

  override def protocolVersion: Int = ShimC.protocolVersion().toInt

  override def start(config: Array[Byte], callbacks: Backend.Callbacks): Either[BackendError, Unit] = {
    NativeBackend.setCallbacks(callbacks)
    for {
      _ <-
        NativeBackend.result(ShimC.setCallbacks(NativeBackend.onEvent, NativeBackend.onWake, NativeBackend.onRequest))
      _ <- NativeBackend.result(NativeBackend.withBytes(config)(run))
    } yield ()
  }

  override def apply(batch: Array[Byte]): Either[BackendError, Unit] =
    NativeBackend.result(NativeBackend.withBytes(batch)(ShimC.applyBatch(_, _)))

  override def wake(): Unit = ShimC.wake()

  override def files: FileAccess = DiskFiles
}
object NativeBackend {

  /** Opens real windows. `start` must run on the main thread of the process. */
  val desktop: Backend = new NativeBackend(ShimC.run(_, _))

  /** A `CFuncPtr` cannot capture a value, so the functions below find the callbacks here.
    * The shim calls them on the thread that started the app.
    */
  private val callbacksOfThread: ThreadLocal[Option[Backend.Callbacks]] =
    ThreadLocal.withInitial(() => none[Backend.Callbacks])

  private def setCallbacks(callbacks: Backend.Callbacks): Unit = callbacksOfThread.set(callbacks.some)

  private val onEvent: CFuncPtr2[Ptr[Byte], CSize, Unit] =
    CFuncPtr2.fromScalaFunction((batch: Ptr[Byte], len: CSize) => handle(batch, len))

  private val onWake: CFuncPtr0[Unit] = CFuncPtr0.fromScalaFunction(() => handleWake())

  private val onRequest: CFuncPtr2[Ptr[Byte], CSize, Unit] =
    CFuncPtr2.fromScalaFunction((request: Ptr[Byte], len: CSize) => handleRequest(request, len))

  private def handle(batch: Ptr[Byte], len: CSize): Unit =
    catching("event") {
      val bytes = readBytes(batch, len)
      callbacksOfThread.get.foreach(_.onEvent(bytes))
    }

  private def handleRequest(request: Ptr[Byte], len: CSize): Unit =
    catching("request") {
      val bytes = readBytes(request, len)
      callbacksOfThread.get.foreach(_.onRequest(bytes))
    }

  private def handleWake(): Unit = catching("wake")(callbacksOfThread.get.foreach(_.onWake()))

  /** An exception that goes into the shim ends the process, so this function catches each one. */
  private def catching(name: String)(body: => Unit): Unit =
    try body
    catch {
      case error: Throwable => System.err.println(s"[gpui4s] The $name callback failed: ${error.toString}")
    }

  private def result(status: CInt): Either[BackendError, Unit] =
    ShimStatus.toResult(status)(readText(ShimC.lastError(_, _)))

  /** Gives a copy of the bytes that is valid only during `f`. */
  private[gpui4s] def withBytes[A](bytes: Array[Byte])(f: (Ptr[Byte], CSize) => A): A = Zone {
    val length = bytes.length.toCSize
    val copy   = alloc[Byte](length + 1.toCSize)
    if (bytes.nonEmpty) {
      val _ = memcpy(copy, bytes.at(0), length)
    } else {
      ()
    }
    f(copy, length)
  }

  private def readBytes(from: Ptr[Byte], length: CSize): Array[Byte] = {
    val bytes = new Array[Byte](length.toInt)
    if (bytes.nonEmpty) {
      val _ = memcpy(bytes.at(0), from, length)
    } else {
      ()
    }
    bytes
  }

  /** Calls a function that copies bytes into a buffer and gives the full length. */
  private[gpui4s] def readAll(copy: (Ptr[Byte], CSize) => CSize): Array[Byte] = Zone {
    // The first call has room for 0 bytes, so it only asks for the length.
    val length = copy(alloc[Byte](1), 0.toCSize)
    val buffer = alloc[Byte](length + 1.toCSize)
    val _      = copy(buffer, length)
    readBytes(buffer, length)
  }

  private[gpui4s] def readText(copy: (Ptr[Byte], CSize) => CSize): String =
    new String(readAll(copy), StandardCharsets.UTF_8)

}
