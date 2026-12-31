//! Version 1 of the protocol between Scala and the shim: the message types and the codecs.
//!
//! The Scala side is the module `gpui4s-protocol`. The 2 codecs are written by hand, and the files
//! in `protocol-fixtures/` prove that they agree. The byte layout is in section 4.4 of the design.
//!
//! All numbers are little-endian. A batch is a header (magic bytes, version, count) and then the
//! messages. A message is an operation code, the length of its payload, and the payload.

mod codec;
mod command;
mod dialog;
mod drawing;
mod error;
mod event;
mod image;
mod layer;
mod menu;
mod motion;
mod number;
mod reader;
mod style;
mod writer;

#[cfg(test)]
mod fixture_tests;
#[cfg(test)]
pub(crate) mod property_tests;
#[cfg(any(test, feature = "test-support"))]
mod test_codec;

pub use codec::{Batch, decode_commands, encode_events};
pub use command::{
    CloseQuestion, Command, EventKind, Focusability, KeyBinding, Listeners, NodeKind, Shortcut,
    TextUpdate, WindowOptions, WindowRole, WindowSize,
};
pub use dialog::{
    DialogResult, FileKind, FilePlace, FilesResult, OpenOptions, PathCount, PathKind, PathsResult,
    PickedFile, SaveOptions,
};
pub use drawing::{ArcDirection, ArcSize, Border, Paint, PathStep, TextAlign};
pub use error::{CodeKind, NumberKind, ProtocolError};
pub use event::{
    ClickSource, ClipboardResult, Event, HoverEvent, KeyPress, Keystroke, Modifiers, MouseButton,
    Position, ScrollDelta, StartFailure,
};
pub use image::{ImageColors, ImageFormat, ImageSource, ImageStyle, ObjectFit};
pub use layer::{Alignment, Layer, Placement, Side};
pub use menu::{Menu, MenuCommand, MenuItem, MenuMark};
pub use motion::{Animation, Easing, Repeat, Transition};
pub use number::{
    ChildIndex, ClickCount, FileId, FileSize, FlexFactor, Fraction, ImageId, Lines, Millis, NodeId,
    Opacity, Pixels, Rems, RequestId, RowCount, RowIndex, TextRevision, WindowId,
};
pub use style::{
    AbsoluteLength, AlignContent, AlignItems, Color, CursorStyle, DefiniteLength, Display,
    FlexDirection, FlexWrap, Length, Overflow, StyleProperty, StylePropertyName, StyleState,
};
#[cfg(any(test, feature = "test-support"))]
pub use test_codec::{decode_events, encode_commands};

/// The version of the byte layout and of the message set. `ProtocolVersion.Current` in
/// `gpui4s-protocol` must have the same value.
pub const PROTOCOL_VERSION: u32 = 1;
