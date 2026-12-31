package gpui4s.protocol

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}

/** The part of a message that has a code from a closed set. */
enum CodeKind derives Eq, Show {
  case NodeKind
  case StyleState
  case StyleProperty
  case Display
  case FlexDirection
  case FlexWrap
  case AlignItems
  case AlignContent
  case LengthUnit
  case CursorStyle
  case Overflow
  case Listeners
  case ClickSource
  case MouseButton
  case HoverEvent
  case ScrollUnit
  case Modifiers
  case Focusability
  case KeyPress
  case KeyChar
  case StartFailure
  case ImageSource
  case ImageFormat
  case ObjectFit
  case ImageColors
  case TextUpdate
  case ClipboardResult
  case Layer
  case Placement
  case Side
  case Alignment
  case Presence
  case Easing
  case Repeat
  case Paint
  case PathStep
  case TextAlign
  case ArcSize
  case ArcDirection
  case PathKind
  case PathCount
  case PathsResult
  case FilePlace
  case FileKind
  case MenuItem
  case MenuMark
  case MenuCommand
  case WindowRole
}

/** The part of a message that has a number with limits. */
enum NumberKind derives Eq, Show {
  case Pixels
  case Rems
  case Fraction
  case FlexFactor
  case Opacity
  case Lines
  case ChildIndex
  case ClickCount
  case RowIndex
  case RowCount
  case Millis
  case FileSize
}

/** Why a decoder could not read a batch. A `position` is the number of bytes before the wrong part.
  * The Rust decoder gives the same error for the same bytes.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
enum ProtocolError derives Eq, Show {

  /** The batch does not start with the magic bytes of its direction. */
  case WrongMagic(found: Long)

  /** The other side has a different version of the protocol. */
  case WrongVersion(found: Long)

  /** The next value needs more bytes than the batch or the payload has. */
  case CutOff(needed: Int, remaining: Int, position: Int)

  /** A length or a count is too large for the bytes that remain after it. */
  case LengthTooLarge(length: Long, remaining: Int, position: Int)

  /** Bytes remain after the last value of a payload, or after the last message. */
  case TrailingBytes(count: Int, position: Int)

  /** A string is not valid UTF-8. The position is the start of the string. */
  case InvalidUtf8(position: Int)

  /** A code, or a bit of a mask, is not known. */
  case UnknownCode(kind: CodeKind, code: Long, position: Int)

  /** A number is not in the range of its type. */
  case NumberOutOfRange(kind: NumberKind, position: Int)
}
object ProtocolError {

  extension (protocolError: ProtocolError) {
    def message: String = protocolError match {
      case ProtocolError.WrongMagic(found) =>
        s"The batch starts with the wrong magic bytes: ${found.show}"
      case ProtocolError.WrongVersion(found) =>
        s"The batch has the protocol version ${found.show}, but this side has ${ProtocolVersion.Current.show}"
      case ProtocolError.CutOff(needed, remaining, position) =>
        s"The value at byte ${position.show} needs ${needed.show} bytes, but ${remaining.show} remain"
      case ProtocolError.LengthTooLarge(length, remaining, position) =>
        s"The length ${length.show} at byte ${position.show} is too large, because ${remaining.show} bytes remain"
      case ProtocolError.TrailingBytes(count, position) =>
        s"${count.show} bytes remain at byte ${position.show}, after the last value"
      case ProtocolError.InvalidUtf8(position) =>
        s"The string at byte ${position.show} is not valid UTF-8"
      case ProtocolError.UnknownCode(kind, code, position) =>
        s"${kind.show} has the unknown code ${code.show} at byte ${position.show}"
      case ProtocolError.NumberOutOfRange(kind, position) =>
        s"${kind.show} has a number that is not in its range at byte ${position.show}"
    }
  }
}
