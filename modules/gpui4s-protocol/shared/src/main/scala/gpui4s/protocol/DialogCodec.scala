package gpui4s.protocol

import cats.syntax.all.*
import gpui4s.core.{FileDialogError, FilePath, OpenOptions, SaveOptions}

/** The bytes of a file dialog and of its answer.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
private[protocol] object DialogCodec {

  /** The first byte of an answer. */
  private object ResultCode {
    val Cancelled: Int   = 0
    val Chosen: Int      = 1
    val Unavailable: Int = 2
    val NotUnicode: Int  = 3
    val Failed: Int      = 4
  }

  def writeOpenOptions(writer: ByteWriter, options: OpenOptions): Unit = {
    CodeTable.pathCount.write(writer, options.count)
    writer.option(options.buttonLabel)(writer.string)
  }

  val openOptions: Decoder[OpenOptions] =
    for {
      count <- CodeTable.pathCount.decoder
      label <- Decoder.option(Decoder.string)
    } yield OpenOptions(count, label)

  def writeSaveOptions(writer: ByteWriter, options: SaveOptions): Unit = {
    writer.option(options.folder)(folder => writer.string(folder.value))
    writer.option(options.name)(writer.string)
  }

  private val filePath: Decoder[FilePath] = Decoder.string.map(FilePath(_))

  val saveOptions: Decoder[SaveOptions] =
    for {
      folder <- Decoder.option(filePath)
      name   <- Decoder.option(Decoder.string)
    } yield SaveOptions(folder, name)

  def writePaths(writer: ByteWriter, paths: List[FilePath]): Unit =
    writer.list(paths)(path => writer.string(path.value))

  val paths: Decoder[List[FilePath]] = Decoder.list(4)(filePath)

  def writeResult(writer: ByteWriter, result: Either[FileDialogError, Option[List[FilePath]]]): Unit = result match {
    case Right(None) => writer.u8(ResultCode.Cancelled)
    case Right(Some(paths)) =>
      writer.u8(ResultCode.Chosen)
      writePaths(writer, paths)
    case Left(FileDialogError.Unavailable) => writer.u8(ResultCode.Unavailable)
    case Left(FileDialogError.NotUnicode(path)) =>
      writer.u8(ResultCode.NotUnicode)
      writer.string(path)
    case Left(FileDialogError.Failed(reason)) =>
      writer.u8(ResultCode.Failed)
      writer.string(reason)
  }

  val result: Decoder[Either[FileDialogError, Option[List[FilePath]]]] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case ResultCode.Cancelled => Decoder.pure(none[List[FilePath]].asRight[FileDialogError])
                  case ResultCode.Chosen => paths.map(_.some.asRight[FileDialogError])
                  case ResultCode.Unavailable =>
                    Decoder.pure(FileDialogError.Unavailable.asLeft[Option[List[FilePath]]])
                  case ResultCode.NotUnicode =>
                    Decoder.string.map(FileDialogError.NotUnicode(_).asLeft[Option[List[FilePath]]])
                  case ResultCode.Failed =>
                    Decoder.string.map(FileDialogError.Failed(_).asLeft[Option[List[FilePath]]])
                  case unknown =>
                    Decoder.fail(ProtocolError.UnknownCode(CodeKind.PathsResult, unknown.toLong, at))
                }
    } yield result

}
