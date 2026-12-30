package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}
import gpui4s.core.{Easing, Millis, Repeat, Transition}

/** An [[gpui4s.core.Animation]] with the properties of its 2 styles.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
final case class AnimationProperties(
  from: List[StyleProperty],
  to: List[StyleProperty],
  duration: Millis,
  easing: Easing,
  repeat: Repeat,
) derives Eq,
      Show

/** The bytes of a transition and of an animation. Each one can be missing. */
private[protocol] object MotionCodec {

  private def writeProperties(writer: ByteWriter, properties: List[StyleProperty]): Unit =
    writer.list(properties)(StyleCodec.write(writer, _))

  private val properties: Decoder[List[StyleProperty]] = Decoder.list(StyleCodec.MinPropertySize)(StyleCodec.decoder)
  private val millis: Decoder[Millis]                  = Decoder.nonNegativeInt(NumberKind.Millis)(Millis.from)

  def writeTransition(writer: ByteWriter, transition: Option[Transition]): Unit =
    writer.option(transition) {
      case Transition(duration, easing) =>
        writer.u32(duration.value)
        CodeTable.easing.write(writer, easing)
    }

  val transition: Decoder[Option[Transition]] = Decoder.option(
    for {
      duration <- millis
      easing   <- CodeTable.easing.decoder
    } yield Transition(duration, easing)
  )

  def writeAnimation(writer: ByteWriter, animation: Option[AnimationProperties]): Unit =
    writer.option(animation) {
      case AnimationProperties(from, to, duration, easing, repeat) =>
        writeProperties(writer, from)
        writeProperties(writer, to)
        writer.u32(duration.value)
        CodeTable.easing.write(writer, easing)
        CodeTable.repeat.write(writer, repeat)
    }

  val animation: Decoder[Option[AnimationProperties]] = Decoder.option(
    for {
      from     <- properties
      to       <- properties
      duration <- millis
      easing   <- CodeTable.easing.decoder
      repeat   <- CodeTable.repeat.decoder
    } yield AnimationProperties(from, to, duration, easing, repeat)
  )

}
