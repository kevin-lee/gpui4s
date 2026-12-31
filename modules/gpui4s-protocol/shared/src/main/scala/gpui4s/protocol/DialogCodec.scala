package gpui4s.protocol

import cats.syntax.all.*
import gpui4s.core.*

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
    val NotAllowed: Int  = 5
  }

  /** The first byte of the place of a file. */
  private object PlaceCode {
    val Path: Int    = 0
    val Browser: Int = 1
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

  private def writeFile(writer: ByteWriter, file: PickedFile): Unit = {
    file.place match {
      case FilePlace.Path(path) =>
        writer.u8(PlaceCode.Path)
        writer.string(path.value)
      case FilePlace.Browser(id, name) =>
        writer.u8(PlaceCode.Browser)
        writer.u64(id.value)
        writer.string(name)
    }
    writer.u64(file.size.value)
    CodeTable.fileKind.write(writer, file.kind)
  }

  private val place: Decoder[FilePlace] =
    for {
      at    <- Decoder.position
      code  <- Decoder.u8
      place <- code match {
                 case PlaceCode.Path => filePath.map(FilePlace.Path(_))
                 case PlaceCode.Browser =>
                   for {
                     id   <- Decoder.u64.map(FileId(_))
                     name <- Decoder.string
                   } yield FilePlace.Browser(id, name)
                 case unknown => Decoder.fail(ProtocolError.UnknownCode(CodeKind.FilePlace, unknown.toLong, at))
               }
    } yield place

  private val file: Decoder[PickedFile] =
    for {
      place <- place
      size  <- Decoder.number(NumberKind.FileSize, Decoder.u64)(ByteCount.from)
      kind  <- CodeTable.fileKind.decoder
    } yield PickedFile(place, size, kind)

  def writeFiles(writer: ByteWriter, files: List[PickedFile]): Unit = writer.list(files)(writeFile(writer, _))

  /** The smallest file has 14 bytes: a path with no character. */
  val files: Decoder[List[PickedFile]] = Decoder.list(14)(file)

  def writePathsResult(writer: ByteWriter, result: Either[FileDialogError, Option[List[FilePath]]]): Unit =
    writeResult(writer, result)(paths => writer.list(paths)(path => writer.string(path.value)))

  def writeFilesResult(writer: ByteWriter, result: Either[FileDialogError, Option[List[PickedFile]]]): Unit =
    writeResult(writer, result)(writeFiles(writer, _))

  private def writeResult[A](writer: ByteWriter, result: Either[FileDialogError, Option[A]])(
    write: A => Unit
  ): Unit = result match {
    case Right(None) => writer.u8(ResultCode.Cancelled)
    case Right(Some(chosen)) =>
      writer.u8(ResultCode.Chosen)
      write(chosen)
    case Left(FileDialogError.Unavailable) => writer.u8(ResultCode.Unavailable)
    case Left(FileDialogError.NotUnicode(path)) =>
      writer.u8(ResultCode.NotUnicode)
      writer.string(path)
    case Left(FileDialogError.Failed(reason)) =>
      writer.u8(ResultCode.Failed)
      writer.string(reason)
    case Left(FileDialogError.NotAllowed) => writer.u8(ResultCode.NotAllowed)
  }

  val pathsResult: Decoder[Either[FileDialogError, Option[List[FilePath]]]] = resultOf(Decoder.list(4)(filePath))

  val filesResult: Decoder[Either[FileDialogError, Option[List[PickedFile]]]] = resultOf(files)

  private def resultOf[A](chosen: Decoder[A]): Decoder[Either[FileDialogError, Option[A]]] = {
    def failed(error: FileDialogError): Either[FileDialogError, Option[A]] = error.asLeft
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case ResultCode.Cancelled => Decoder.pure(none[A].asRight[FileDialogError])
                  case ResultCode.Chosen => chosen.map(_.some.asRight[FileDialogError])
                  case ResultCode.Unavailable => Decoder.pure(failed(FileDialogError.Unavailable))
                  case ResultCode.NotUnicode => Decoder.string.map(path => failed(FileDialogError.NotUnicode(path)))
                  case ResultCode.Failed => Decoder.string.map(reason => failed(FileDialogError.Failed(reason)))
                  case ResultCode.NotAllowed => Decoder.pure(failed(FileDialogError.NotAllowed))
                  case unknown =>
                    Decoder.fail(ProtocolError.UnknownCode(CodeKind.PathsResult, unknown.toLong, at))
                }
    } yield result
  }

}
