package files

import cats.syntax.all.*
import gpui4s.ui.*

import java.nio.charset.StandardCharsets
import java.nio.file.{Files as Disk, Paths}
import scala.concurrent.{blocking, ExecutionContext, Future}

/** The list of files in a real window, with the menu bar of macOS: `sbt filesNative/run`.
  *
  * It reads and writes the files on another thread, so the window reacts in the meantime.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object FilesApp extends Gpui4sApp[Future, Files.Model, Files.Msg] {

  override def window: WindowOptions = WindowOptions("Files", 640.px, 480.px)

  override def keyBindings(model: Files.Model): List[KeyBinding] = Files.keyBindings

  override def menus(model: Files.Model): List[Menu] = Files.menus

  override def program: Program[Future, Files.Model, Files.Msg] =
    Program(
      init = (Files.initial, Cmd.none),
      update = Files.update(read, write),
      view = Files.view,
      subscriptions = _ => Sub.none,
    )

  @SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
  private def read(paths: List[FilePath]): Future[List[Files.Entry]] =
    Future(blocking(paths.map(path => Files.Entry(path, linesOf(path)))))(ExecutionContext.global)

  /** A file that the app cannot read does not stop the other ones. */
  private def linesOf(path: FilePath): Either[String, Int] =
    if (Disk.isDirectory(Paths.get(path.value))) "a folder".asLeft
    else
      Either
        .catchNonFatal(new String(Disk.readAllBytes(Paths.get(path.value)), StandardCharsets.UTF_8))
        .bimap(_ => "cannot be read", Files.countLines)

  @SuppressWarnings(Array("org.wartremover.warts.GlobalExecutionContext"))
  private def write(path: FilePath, text: String): Future[Unit] =
    Future {
      val _ = blocking(Disk.write(Paths.get(path.value), text.getBytes(StandardCharsets.UTF_8)))
    }(ExecutionContext.global)

}
