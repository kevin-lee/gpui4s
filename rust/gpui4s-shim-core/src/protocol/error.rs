use std::fmt;

use super::PROTOCOL_VERSION;

/// The part of a message that has a code from a closed set.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CodeKind {
    NodeKind,
    StyleState,
    StyleProperty,
    Display,
    FlexDirection,
    FlexWrap,
    AlignItems,
    AlignContent,
    LengthUnit,
    CursorStyle,
    Overflow,
    Listeners,
    ClickSource,
    MouseButton,
    HoverEvent,
    ScrollUnit,
    Modifiers,
    Focusability,
    KeyPress,
    KeyChar,
    StartFailure,
    ImageSource,
    ImageFormat,
    ObjectFit,
    ImageColors,
    TextUpdate,
    ClipboardResult,
    Layer,
    Placement,
    Side,
    Alignment,
    Presence,
    Easing,
    Repeat,
    Paint,
    PathStep,
    TextAlign,
    ArcSize,
    ArcDirection,
    PathKind,
    PathCount,
    PathsResult,
    FilePlace,
    FileKind,
    MenuItem,
    MenuMark,
    MenuCommand,
    WindowRole,
}

/// The part of a message that has a number with limits.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NumberKind {
    Pixels,
    Rems,
    Fraction,
    FlexFactor,
    Opacity,
    Lines,
    ChildIndex,
    ClickCount,
    RowIndex,
    RowCount,
    Millis,
    FileSize,
}

/// Why a decoder could not read a batch. A `position` is the number of bytes before the wrong
/// part. The Scala decoder gives the same error for the same bytes.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProtocolError {
    /// The batch does not start with the magic bytes of its direction.
    WrongMagic { found: u32 },
    /// The other side has a different version of the protocol.
    WrongVersion { found: u32 },
    /// The next value needs more bytes than the batch or the payload has.
    CutOff {
        needed: usize,
        remaining: usize,
        position: usize,
    },
    /// A length or a count is too large for the bytes that remain after it.
    LengthTooLarge {
        length: u32,
        remaining: usize,
        position: usize,
    },
    /// Bytes remain after the last value of a payload, or after the last message.
    TrailingBytes { count: usize, position: usize },
    /// A string is not valid UTF-8. The position is the start of the string.
    InvalidUtf8 { position: usize },
    /// A code, or a bit of a mask, is not known.
    UnknownCode {
        kind: CodeKind,
        code: u32,
        position: usize,
    },
    /// A number is not in the range of its type.
    NumberOutOfRange { kind: NumberKind, position: usize },
}

impl fmt::Display for ProtocolError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ProtocolError::WrongMagic { found } => {
                write!(
                    formatter,
                    "The batch starts with the wrong magic bytes: {found}"
                )
            }
            ProtocolError::WrongVersion { found } => write!(
                formatter,
                "The batch has the protocol version {found}, but this side has {PROTOCOL_VERSION}"
            ),
            ProtocolError::CutOff {
                needed,
                remaining,
                position,
            } => write!(
                formatter,
                "The value at byte {position} needs {needed} bytes, but {remaining} remain"
            ),
            ProtocolError::LengthTooLarge {
                length,
                remaining,
                position,
            } => write!(
                formatter,
                "The length {length} at byte {position} is too large, because {remaining} bytes remain"
            ),
            ProtocolError::TrailingBytes { count, position } => write!(
                formatter,
                "{count} bytes remain at byte {position}, after the last value"
            ),
            ProtocolError::InvalidUtf8 { position } => {
                write!(
                    formatter,
                    "The string at byte {position} is not valid UTF-8"
                )
            }
            ProtocolError::UnknownCode {
                kind,
                code,
                position,
            } => write!(
                formatter,
                "{kind:?} has the unknown code {code} at byte {position}"
            ),
            ProtocolError::NumberOutOfRange { kind, position } => write!(
                formatter,
                "{kind:?} has a number that is not in its range at byte {position}"
            ),
        }
    }
}

impl std::error::Error for ProtocolError {}
