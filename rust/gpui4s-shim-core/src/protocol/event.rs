use super::command::EventKind;
use super::number::{ClickCount, Lines, NodeId, Pixels, WindowId};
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

coded_enum! {
    /// A button of the mouse.
    MouseButton (MouseButton) {
        Left = 0,
        Right = 1,
        Middle = 2,
        NavigateBack = 3,
        NavigateForward = 4,
    }
}

/// The code for no button, where a [`MouseButton`] can be absent.
pub(super) const NO_BUTTON: u8 = 255;

coded_enum! {
    /// What the mouse did with a node that listens to it.
    HoverEvent (HoverEvent) {
        Entered = 0,
        Left = 1,
    }
}

/// How far a person scrolled. A positive number moves the content to the right or down.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum ScrollDelta {
    /// For example from a trackpad.
    InPixels { x: Pixels, y: Pixels },
    /// For example from a mouse wheel.
    InLines { x: Lines, y: Lines },
}

/// The first byte of a [`ScrollDelta`].
pub(super) mod scroll_unit {
    pub const PIXELS: u8 = 0;
    pub const LINES: u8 = 1;
}

/// The keys that a person held during a click or another mouse event.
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
    MouseDown {
        node: NodeId,
        button: MouseButton,
        position: Position,
        modifiers: Modifiers,
        count: ClickCount,
    },
    MouseUp {
        node: NodeId,
        button: MouseButton,
        position: Position,
        modifiers: Modifiers,
        count: ClickCount,
    },
    MouseMove {
        node: NodeId,
        position: Position,
        /// The button that is down, if there is one.
        pressed: Option<MouseButton>,
        modifiers: Modifiers,
    },
    Hover {
        node: NodeId,
        event: HoverEvent,
    },
    Scroll {
        node: NodeId,
        position: Position,
        delta: ScrollDelta,
        modifiers: Modifiers,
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
    pub const MOUSE_DOWN: u16 = 0x0002;
    pub const MOUSE_UP: u16 = 0x0003;
    pub const MOUSE_MOVE: u16 = 0x0004;
    pub const HOVER: u16 = 0x0005;
    pub const SCROLL: u16 = 0x0006;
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

impl Write for Position {
    fn write(&self, writer: &mut Writer) {
        self.x.write(writer);
        self.y.write(writer);
    }
}

impl Write for ScrollDelta {
    fn write(&self, writer: &mut Writer) {
        match self {
            ScrollDelta::InPixels { x, y } => {
                writer.u8(scroll_unit::PIXELS);
                x.write(writer);
                y.write(writer);
            }
            ScrollDelta::InLines { x, y } => {
                writer.u8(scroll_unit::LINES);
                x.write(writer);
                y.write(writer);
            }
        }
    }
}

impl Event {
    /// The node that must listen to this event, and the kind of the event. An event of a window or
    /// of the app has none.
    pub fn target(&self) -> Option<(NodeId, EventKind)> {
        match self {
            Event::Click { node, .. } => Some((*node, EventKind::Click)),
            Event::MouseDown { node, .. } => Some((*node, EventKind::MouseDown)),
            Event::MouseUp { node, .. } => Some((*node, EventKind::MouseUp)),
            Event::MouseMove { node, .. } => Some((*node, EventKind::MouseMove)),
            Event::Hover { node, .. } => Some((*node, EventKind::Hover)),
            Event::Scroll { node, .. } => Some((*node, EventKind::Scroll)),
            Event::WindowOpened { .. }
            | Event::WindowClosed { .. }
            | Event::StartFailed { .. }
            | Event::CloseDelayed => None,
        }
    }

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
                position.write(payload);
                payload.u8(modifiers.mask());
                count.write(payload);
            }),
            Event::MouseDown {
                node,
                button,
                position,
                modifiers,
                count,
            } => writer.message(code::MOUSE_DOWN, |payload| {
                node.write(payload);
                button.write(payload);
                position.write(payload);
                payload.u8(modifiers.mask());
                count.write(payload);
            }),
            Event::MouseUp {
                node,
                button,
                position,
                modifiers,
                count,
            } => writer.message(code::MOUSE_UP, |payload| {
                node.write(payload);
                button.write(payload);
                position.write(payload);
                payload.u8(modifiers.mask());
                count.write(payload);
            }),
            Event::MouseMove {
                node,
                position,
                pressed,
                modifiers,
            } => writer.message(code::MOUSE_MOVE, |payload| {
                node.write(payload);
                position.write(payload);
                payload.u8(pressed.map_or(NO_BUTTON, MouseButton::code));
                payload.u8(modifiers.mask());
            }),
            Event::Hover { node, event } => writer.message(code::HOVER, |payload| {
                node.write(payload);
                event.write(payload);
            }),
            Event::Scroll {
                node,
                position,
                delta,
                modifiers,
            } => writer.message(code::SCROLL, |payload| {
                node.write(payload);
                position.write(payload);
                delta.write(payload);
                payload.u8(modifiers.mask());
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
