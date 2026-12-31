use super::command::EventKind;
use super::dialog::{FilesResult, PathsResult, PickedFile};
use super::number::{
    ClickCount, ImageId, Lines, NodeId, Pixels, RequestId, RowCount, RowIndex, TextRevision,
    WindowId,
};
use super::reader::{Read, Reader, Result};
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

/// The keys that a person held during another event.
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

    pub(super) const KNOWN: u8 = 0b1_1111;

    /// The keys with a bit in the mask. It ignores the other bits.
    pub(super) fn from_mask(mask: u8) -> Self {
        let has = |bit: u8| mask & (1 << bit) != 0;
        Self {
            control: has(0),
            alt: has(1),
            shift: has(2),
            platform: has(3),
            function: has(4),
        }
    }
}

coded_enum! {
    /// If a key went down now, or was down before.
    KeyPress (KeyPress) {
        New = 0,
        /// The keyboard repeats a key that a person holds down.
        Held = 1,
    }
}

/// A key of the keyboard, with the keys that a person held.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Keystroke {
    /// The name that GPUI gives to the key, for example `a`, `enter` or `up`.
    pub key: String,
    /// The text that the key types, if it types one.
    pub key_char: Option<String>,
    pub modifiers: Modifiers,
}

/// The byte before an optional text.
pub(super) mod key_char {
    pub const ABSENT: u8 = 0;
    pub const PRESENT: u8 = 1;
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

/// The answer to a question for the text of the clipboard.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ClipboardResult {
    /// The clipboard is empty, or has something that is not a text.
    NoText,
    Text {
        text: String,
    },
    /// The page of a browser has no clipboard, for example because it does not use HTTPS.
    Unavailable,
    /// The browser or the person refused. `message` is the text of the browser.
    Denied {
        message: String,
    },
}

/// The first byte of a [`ClipboardResult`].
pub(super) mod clipboard_result {
    pub const NO_TEXT: u8 = 0;
    pub const TEXT: u8 = 1;
    pub const UNAVAILABLE: u8 = 2;
    pub const DENIED: u8 = 3;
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
    KeyDown {
        node: NodeId,
        keystroke: Keystroke,
        press: KeyPress,
    },
    KeyUp {
        node: NodeId,
        keystroke: Keystroke,
    },
    /// The node has the focus of the keyboard now.
    Focus {
        node: NodeId,
    },
    /// The node had the focus of the keyboard before.
    Blur {
        node: NodeId,
    },
    /// A person changed the text of a text field, also with text of the Input Method Editor (IME) that
    /// is not finished. `text` is the whole text.
    TextChanged {
        node: NodeId,
        revision: TextRevision,
        text: String,
    },
    /// A virtual list needs these rows for the frame that GPUI draws now. Scala answers with a batch
    /// before it returns. The front end gives it to Scala with an own callback.
    RowsNeeded {
        node: NodeId,
        first: RowIndex,
        count: RowCount,
        /// The other children that must stay, because a person used them.
        keep: Vec<NodeId>,
    },
    /// A person pressed the keys of an action, and this node handles it.
    ActionCalled {
        node: NodeId,
        action: String,
    },
    /// A person pressed Escape or a mouse button outside this popup.
    Dismissed {
        node: NodeId,
    },
    /// A person dropped the node `source` on the node `target`, which accepts it.
    Dropped {
        target: NodeId,
        source: NodeId,
        /// Where the mouse is.
        position: Position,
        /// The place of the top left corner of `target`, and its size.
        origin: Position,
        width: Pixels,
        height: Pixels,
        modifiers: Modifiers,
    },
    /// A person dropped files from another app on the node `target`, which accepts them. The other fields
    /// are the same as in `Dropped`.
    FilesDropped {
        target: NodeId,
        files: Vec<PickedFile>,
        position: Position,
        origin: Position,
        width: Pixels,
        height: Pixels,
        modifiers: Modifiers,
    },
    /// A canvas has this size in the frame that GPUI draws now, and it needs a drawing for it. Scala
    /// answers as for `RowsNeeded`.
    CanvasResized {
        node: NodeId,
        width: Pixels,
        height: Pixels,
    },
    WindowOpened {
        id: WindowId,
    },
    WindowClosed {
        id: WindowId,
    },
    /// A person wants to close a window that is not the main one. It stays open until Scala closes it.
    WindowCloseRequested {
        id: WindowId,
    },
    /// A window that is not the main one did not open. The app continues. `message` is the text of GPUI.
    WindowNotOpened {
        id: WindowId,
        message: String,
    },
    /// The start of the app failed. It answers no command, and the app has nothing to show.
    StartFailed {
        failure: StartFailure,
    },
    /// A person selected "wait" in the question before a close.
    CloseDelayed,
    /// The shim cannot show an image, for example because its bytes are broken or its address does
    /// not answer. It comes one time for each image.
    ImageFailed {
        id: ImageId,
        message: String,
    },
    ClipboardRead {
        request: RequestId,
        result: ClipboardResult,
    },
    /// The answer to `ChoosePaths` for folders and to `ChooseSavePath`.
    PathsChosen {
        request: RequestId,
        result: PathsResult,
    },
    /// The answer to `ChoosePaths` for files.
    FilesChosen {
        request: RequestId,
        result: FilesResult,
    },
}

/// The operation codes of the events.
pub(super) mod code {
    pub const CLICK: u16 = 0x0001;
    pub const MOUSE_DOWN: u16 = 0x0002;
    pub const MOUSE_UP: u16 = 0x0003;
    pub const MOUSE_MOVE: u16 = 0x0004;
    pub const HOVER: u16 = 0x0005;
    pub const SCROLL: u16 = 0x0006;
    pub const KEY_DOWN: u16 = 0x0007;
    pub const KEY_UP: u16 = 0x0008;
    pub const FOCUS: u16 = 0x0009;
    pub const BLUR: u16 = 0x000a;
    pub const TEXT_CHANGED: u16 = 0x000b;
    pub const ROWS_NEEDED: u16 = 0x000c;
    pub const ACTION_CALLED: u16 = 0x000d;
    pub const DISMISSED: u16 = 0x000e;
    pub const DROPPED: u16 = 0x000f;
    pub const CANVAS_RESIZED: u16 = 0x0010;
    pub const FILES_DROPPED: u16 = 0x0011;
    pub const WINDOW_OPENED: u16 = 0x0020;
    pub const WINDOW_CLOSED: u16 = 0x0021;
    pub const WINDOW_CLOSE_REQUESTED: u16 = 0x0022;
    pub const WINDOW_NOT_OPENED: u16 = 0x0023;
    pub const START_FAILED: u16 = 0x0030;
    pub const CLOSE_DELAYED: u16 = 0x0031;
    pub const IMAGE_FAILED: u16 = 0x0040;
    pub const CLIPBOARD_READ: u16 = 0x0050;
    pub const PATHS_CHOSEN: u16 = 0x0060;
    pub const FILES_CHOSEN: u16 = 0x0061;
}

/// The first byte of the payload of [`Event::StartFailed`].
pub(super) mod start_failure {
    pub const WINDOW_NOT_OPENED: u8 = 0;
    pub const FONT_NOT_LOADED: u8 = 1;
}

impl Read for Position {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(Position {
            x: Pixels::read(reader)?,
            y: Pixels::read(reader)?,
        })
    }
}

impl Write for Position {
    fn write(&self, writer: &mut Writer) {
        self.x.write(writer);
        self.y.write(writer);
    }
}

impl Write for Keystroke {
    fn write(&self, writer: &mut Writer) {
        writer.string(&self.key);
        match &self.key_char {
            None => writer.u8(key_char::ABSENT),
            Some(text) => {
                writer.u8(key_char::PRESENT);
                writer.string(text);
            }
        }
        writer.u8(self.modifiers.mask());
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

impl Write for ClipboardResult {
    fn write(&self, writer: &mut Writer) {
        match self {
            ClipboardResult::NoText => writer.u8(clipboard_result::NO_TEXT),
            ClipboardResult::Text { text } => {
                writer.u8(clipboard_result::TEXT);
                writer.string(text);
            }
            ClipboardResult::Unavailable => writer.u8(clipboard_result::UNAVAILABLE),
            ClipboardResult::Denied { message } => {
                writer.u8(clipboard_result::DENIED);
                writer.string(message);
            }
        }
    }
}

impl Event {
    /// The node that must listen to this event, and the kind of the event. An event of a window or
    /// of the app has none, and a text field always sends its changes.
    pub fn target(&self) -> Option<(NodeId, EventKind)> {
        match self {
            Event::Click { node, .. } => Some((*node, EventKind::Click)),
            Event::MouseDown { node, .. } => Some((*node, EventKind::MouseDown)),
            Event::MouseUp { node, .. } => Some((*node, EventKind::MouseUp)),
            Event::MouseMove { node, .. } => Some((*node, EventKind::MouseMove)),
            Event::Hover { node, .. } => Some((*node, EventKind::Hover)),
            Event::Scroll { node, .. } => Some((*node, EventKind::Scroll)),
            Event::KeyDown { node, .. } => Some((*node, EventKind::KeyDown)),
            Event::KeyUp { node, .. } => Some((*node, EventKind::KeyUp)),
            Event::Focus { node } => Some((*node, EventKind::Focus)),
            Event::Blur { node } => Some((*node, EventKind::Blur)),
            Event::Dismissed { node } => Some((*node, EventKind::Dismiss)),
            Event::TextChanged { .. }
            | Event::RowsNeeded { .. }
            | Event::ActionCalled { .. }
            | Event::Dropped { .. }
            | Event::FilesDropped { .. }
            | Event::CanvasResized { .. }
            | Event::WindowOpened { .. }
            | Event::WindowClosed { .. }
            | Event::WindowCloseRequested { .. }
            | Event::WindowNotOpened { .. }
            | Event::StartFailed { .. }
            | Event::CloseDelayed
            | Event::ImageFailed { .. }
            | Event::ClipboardRead { .. }
            | Event::PathsChosen { .. }
            | Event::FilesChosen { .. } => None,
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
            Event::KeyDown {
                node,
                keystroke,
                press,
            } => writer.message(code::KEY_DOWN, |payload| {
                node.write(payload);
                keystroke.write(payload);
                press.write(payload);
            }),
            Event::KeyUp { node, keystroke } => writer.message(code::KEY_UP, |payload| {
                node.write(payload);
                keystroke.write(payload);
            }),
            Event::Focus { node } => writer.message(code::FOCUS, |payload| node.write(payload)),
            Event::Blur { node } => writer.message(code::BLUR, |payload| node.write(payload)),
            Event::TextChanged {
                node,
                revision,
                text,
            } => writer.message(code::TEXT_CHANGED, |payload| {
                node.write(payload);
                revision.write(payload);
                payload.string(text);
            }),
            Event::RowsNeeded {
                node,
                first,
                count,
                keep,
            } => writer.message(code::ROWS_NEEDED, |payload| {
                node.write(payload);
                first.write(payload);
                count.write(payload);
                payload.list(keep);
            }),
            Event::ActionCalled { node, action } => {
                writer.message(code::ACTION_CALLED, |payload| {
                    node.write(payload);
                    payload.string(action);
                });
            }
            Event::Dismissed { node } => {
                writer.message(code::DISMISSED, |payload| node.write(payload));
            }
            Event::Dropped {
                target,
                source,
                position,
                origin,
                width,
                height,
                modifiers,
            } => writer.message(code::DROPPED, |payload| {
                target.write(payload);
                source.write(payload);
                position.write(payload);
                origin.write(payload);
                width.write(payload);
                height.write(payload);
                payload.u8(modifiers.mask());
            }),
            Event::FilesDropped {
                target,
                files,
                position,
                origin,
                width,
                height,
                modifiers,
            } => writer.message(code::FILES_DROPPED, |payload| {
                target.write(payload);
                payload.list(files);
                position.write(payload);
                origin.write(payload);
                width.write(payload);
                height.write(payload);
                payload.u8(modifiers.mask());
            }),
            Event::CanvasResized {
                node,
                width,
                height,
            } => writer.message(code::CANVAS_RESIZED, |payload| {
                node.write(payload);
                width.write(payload);
                height.write(payload);
            }),
            Event::WindowOpened { id } => {
                writer.message(code::WINDOW_OPENED, |payload| id.write(payload));
            }
            Event::WindowClosed { id } => {
                writer.message(code::WINDOW_CLOSED, |payload| id.write(payload));
            }
            Event::WindowCloseRequested { id } => {
                writer.message(code::WINDOW_CLOSE_REQUESTED, |payload| id.write(payload));
            }
            Event::WindowNotOpened { id, message } => {
                writer.message(code::WINDOW_NOT_OPENED, |payload| {
                    id.write(payload);
                    payload.string(message);
                });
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
            Event::ImageFailed { id, message } => {
                writer.message(code::IMAGE_FAILED, |payload| {
                    id.write(payload);
                    payload.string(message);
                });
            }
            Event::ClipboardRead { request, result } => {
                writer.message(code::CLIPBOARD_READ, |payload| {
                    request.write(payload);
                    result.write(payload);
                });
            }
            Event::PathsChosen { request, result } => {
                writer.message(code::PATHS_CHOSEN, |payload| {
                    request.write(payload);
                    result.write(payload);
                });
            }
            Event::FilesChosen { request, result } => {
                writer.message(code::FILES_CHOSEN, |payload| {
                    request.write(payload);
                    result.write(payload);
                });
            }
        }
    }
}
