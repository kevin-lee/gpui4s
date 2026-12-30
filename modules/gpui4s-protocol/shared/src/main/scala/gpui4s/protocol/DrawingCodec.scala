package gpui4s.protocol

import gpui4s.core.{Color, Paint, PaintBorder, Path, PathStep, Pixels, Position}

/** The bytes of a [[gpui4s.core.Paint]].
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
private[protocol] object DrawingCodec {

  /** The fewest bytes of a paint: a filled path with no step. */
  val MinPaintSize: Int = 9

  /** The first byte of a paint. */
  private object PaintCode {
    val Rectangle: Int = 0
    val Fill: Int      = 1
    val Stroke: Int    = 2
    val Text: Int      = 3
  }

  /** The first byte of a step of a path. */
  private object StepCode {
    val MoveTo: Int  = 0
    val LineTo: Int  = 1
    val CurveTo: Int = 2
    val CubicTo: Int = 3
    val ArcTo: Int   = 4
    val Close: Int   = 5
  }

  private def writePosition(writer: ByteWriter, position: Position): Unit = StyleCodec.writePosition(writer, position)
  private def writeColor(writer: ByteWriter, color: Color): Unit          = StyleCodec.writeColor(writer, color)

  private def writeStep(writer: ByteWriter, step: PathStep): Unit = step match {
    case PathStep.MoveTo(end) =>
      writer.u8(StepCode.MoveTo)
      writePosition(writer, end)
    case PathStep.LineTo(end) =>
      writer.u8(StepCode.LineTo)
      writePosition(writer, end)
    case PathStep.CurveTo(end, control) =>
      writer.u8(StepCode.CurveTo)
      writePosition(writer, end)
      writePosition(writer, control)
    case PathStep.CubicTo(end, firstControl, secondControl) =>
      writer.u8(StepCode.CubicTo)
      writePosition(writer, end)
      writePosition(writer, firstControl)
      writePosition(writer, secondControl)
    case PathStep.ArcTo(end, radius, size, direction) =>
      writer.u8(StepCode.ArcTo)
      writePosition(writer, end)
      writer.f32(radius.value)
      CodeTable.arcSize.write(writer, size)
      CodeTable.arcDirection.write(writer, direction)
    case PathStep.Close => writer.u8(StepCode.Close)
  }

  private def writePath(writer: ByteWriter, path: Path): Unit =
    writer.list(path.steps.toList)(writeStep(writer, _))

  def write(writer: ByteWriter, paint: Paint): Unit = paint match {
    case Paint.Rectangle(origin, width, height, radius, background, outline) =>
      writer.u8(PaintCode.Rectangle)
      writePosition(writer, origin)
      writer.f32(width.value)
      writer.f32(height.value)
      writer.f32(radius.value)
      writer.option(background)(writeColor(writer, _))
      writer.option(outline) {
        case PaintBorder(width, color) =>
          writer.f32(width.value)
          writeColor(writer, color)
      }
    case Paint.Fill(path, color) =>
      writer.u8(PaintCode.Fill)
      writePath(writer, path)
      writeColor(writer, color)
    case Paint.Stroke(path, width, color) =>
      writer.u8(PaintCode.Stroke)
      writePath(writer, path)
      writer.f32(width.value)
      writeColor(writer, color)
    case Paint.Text(content, position, align, size, color) =>
      writer.u8(PaintCode.Text)
      writer.string(content)
      writePosition(writer, position)
      CodeTable.textAlign.write(writer, align)
      writer.option(size)(StyleCodec.writeAbsoluteLength(writer, _))
      writer.option(color)(writeColor(writer, _))
  }

  private val pixels: Decoder[Pixels]     = StyleCodec.pixels
  private val position: Decoder[Position] = StyleCodec.position
  private val color: Decoder[Color]       = StyleCodec.color

  private val step: Decoder[PathStep] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case StepCode.MoveTo => position.map(PathStep.MoveTo(_))
                  case StepCode.LineTo => position.map(PathStep.LineTo(_))
                  case StepCode.CurveTo =>
                    for {
                      end     <- position
                      control <- position
                    } yield PathStep.CurveTo(end, control)
                  case StepCode.CubicTo =>
                    for {
                      end           <- position
                      firstControl  <- position
                      secondControl <- position
                    } yield PathStep.CubicTo(end, firstControl, secondControl)
                  case StepCode.ArcTo =>
                    for {
                      end       <- position
                      radius    <- pixels
                      size      <- CodeTable.arcSize.decoder
                      direction <- CodeTable.arcDirection.decoder
                    } yield PathStep.ArcTo(end, radius, size, direction)
                  case StepCode.Close => Decoder.pure(PathStep.Close)
                  case unknown =>
                    Decoder.fail(ProtocolError.UnknownCode(CodeKind.PathStep, unknown.toLong, at))
                }
    } yield result

  private val path: Decoder[Path] = Decoder.list(1)(step).map(steps => Path(steps.toVector))

  private val border: Decoder[PaintBorder] =
    for {
      width <- pixels
      color <- color
    } yield PaintBorder(width, color)

  val decoder: Decoder[Paint] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case PaintCode.Rectangle =>
                    for {
                      origin     <- position
                      width      <- pixels
                      height     <- pixels
                      radius     <- pixels
                      background <- Decoder.option(color)
                      outline    <- Decoder.option(border)
                    } yield Paint.Rectangle(origin, width, height, radius, background, outline)
                  case PaintCode.Fill =>
                    for {
                      path  <- path
                      color <- color
                    } yield Paint.Fill(path, color)
                  case PaintCode.Stroke =>
                    for {
                      path  <- path
                      width <- pixels
                      color <- color
                    } yield Paint.Stroke(path, width, color)
                  case PaintCode.Text =>
                    for {
                      content  <- Decoder.string
                      position <- position
                      align    <- CodeTable.textAlign.decoder
                      size     <- Decoder.option(StyleCodec.absoluteLength)
                      color    <- Decoder.option(color)
                    } yield Paint.Text(content, position, align, size, color)
                  case unknown =>
                    Decoder.fail(ProtocolError.UnknownCode(CodeKind.Paint, unknown.toLong, at))
                }
    } yield result

}
