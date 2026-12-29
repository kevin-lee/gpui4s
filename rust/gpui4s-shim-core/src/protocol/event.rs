use super::number::{ClickCount, NodeId, Pixels, WindowId};
use super::style::coded_enum;
use super::writer::{Write, Writer};

coded_enum! {
    /// What made a click.
    ClickSource (ClickSource) {
        Mouse = 0,
        Keyboard = 1,
        Touch = 2,
    }
}

/// The keys that a person held during a click.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Modifiers {
    pub control: bool,
    pub alt: bool,
    pub shift: bool,
    /// The Command key on macOS, the Windows key on Windows and the Super key on Linux.
    pub platform: bool,
    pub function: bool,
}

impl Modifiers {
    /// One bit for each key, from the lowest bit in the order of the fields.
    pub fn mask(self) -> u8 {
        u8::from(self.control)
            | u8::from(self.alt) << 1
            | u8::from(self.shift) << 2
            | u8::from(self.platform) << 3
            | u8::from(self.function) << 4
    }
}

/// A point in a window, from the top left corner of the window content.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Position {
    pub x: Pixels,
    pub y: Pixels,
}

/// Why the app has nothing to show after its start. `message` is the text of GPUI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum StartFailure {
    WindowNotOpened { id: WindowId, message: String },
    FontNotLoaded { message: String },
}

/// A message from the shim to Scala.
#[derive(Debug, Clone, PartialEq)]
pub enum Event {
    Click {
        node: NodeId,
        source: ClickSource,
        position: Position,
        modifiers: Modifiers,
        count: ClickCount,
    },
    WindowOpened {
        id: WindowId,
    },
    WindowClosed {
        id: WindowId,
    },
    /// The start of the app failed. It answers no command, and the app has nothing to show.
    StartFailed {
        failure: StartFailure,
    },
    /// A person selected "wait" in the question before a close.
    CloseDelayed,
}

/// The operation codes of the events.
pub(super) mod code {
    pub const CLICK: u16 = 0x0001;
    pub const WINDOW_OPENED: u16 = 0x0020;
    pub const WINDOW_CLOSED: u16 = 0x0021;
    pub const START_FAILED: u16 = 0x0030;
    pub const CLOSE_DELAYED: u16 = 0x0031;
}

/// The first byte of the payload of [`Event::StartFailed`].
pub(super) mod start_failure {
    pub const WINDOW_NOT_OPENED: u8 = 0;
    pub const FONT_NOT_LOADED: u8 = 1;
}

impl Event {
    pub(super) fn write(&self, writer: &mut Writer) {
        match self {
            Event::Click {
                node,
                source,
                position,
                modifiers,
                count,
            } => writer.message(code::CLICK, |payload| {
                node.write(payload);
                source.write(payload);
                position.x.write(payload);
                position.y.write(payload);
                payload.u8(modifiers.mask());
                count.write(payload);
            }),
            Event::WindowOpened { id } => {
                writer.message(code::WINDOW_OPENED, |payload| id.write(payload));
            }
            Event::WindowClosed { id } => {
                writer.message(code::WINDOW_CLOSED, |payload| id.write(payload));
            }
            Event::StartFailed { failure } => {
                writer.message(code::START_FAILED, |payload| match failure {
                    StartFailure::WindowNotOpened { id, message } => {
                        payload.u8(start_failure::WINDOW_NOT_OPENED);
                        id.write(payload);
                        payload.string(message);
                    }
                    StartFailure::FontNotLoaded { message } => {
                        payload.u8(start_failure::FONT_NOT_LOADED);
                        payload.string(message);
                    }
                });
            }
            Event::CloseDelayed => writer.message(code::CLOSE_DELAYED, |_payload| ()),
        }
    }
}
