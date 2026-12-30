package gpui4s.protocol

import gpui4s.core.{Layer, Placement}

/** The bytes of a [[gpui4s.core.Layer]] and of the place of a popup.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
private[protocol] object LayerCodec {

  /** The first byte of a layer. */
  private object LayerCode {
    val InLayout: Int = 0
    val Popup: Int    = 1
    val Menu: Int     = 2
    val Tooltip: Int  = 3
  }

  /** The first byte of a placement. */
  private object PlacementCode {
    val Beside: Int = 0
    val At: Int     = 1
  }

  def write(writer: ByteWriter, layer: Layer): Unit = layer match {
    case Layer.InLayout => writer.u8(LayerCode.InLayout)
    case Layer.Popup(placement) =>
      writer.u8(LayerCode.Popup)
      writePlacement(writer, placement)
    case Layer.Menu(placement) =>
      writer.u8(LayerCode.Menu)
      writePlacement(writer, placement)
    case Layer.Tooltip => writer.u8(LayerCode.Tooltip)
  }

  private def writePlacement(writer: ByteWriter, placement: Placement): Unit = placement match {
    case Placement.Beside(side, alignment, space) =>
      writer.u8(PlacementCode.Beside)
      CodeTable.side.write(writer, side)
      CodeTable.alignment.write(writer, alignment)
      writer.f32(space.value)
    case Placement.At(position) =>
      writer.u8(PlacementCode.At)
      StyleCodec.writePosition(writer, position)
  }

  private val placement: Decoder[Placement] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case PlacementCode.Beside =>
                    for {
                      side      <- CodeTable.side.decoder
                      alignment <- CodeTable.alignment.decoder
                      space     <- StyleCodec.pixels
                    } yield Placement.Beside(side, alignment, space)
                  case PlacementCode.At => StyleCodec.position.map(Placement.At(_))
                  case unknown =>
                    Decoder.fail(ProtocolError.UnknownCode(CodeKind.Placement, unknown.toLong, at))
                }
    } yield result

  val decoder: Decoder[Layer] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case LayerCode.InLayout => Decoder.pure(Layer.InLayout)
                  case LayerCode.Popup => placement.map(Layer.Popup(_))
                  case LayerCode.Menu => placement.map(Layer.Menu(_))
                  case LayerCode.Tooltip => Decoder.pure(Layer.Tooltip)
                  case unknown => Decoder.fail(ProtocolError.UnknownCode(CodeKind.Layer, unknown.toLong, at))
                }
    } yield result

}
