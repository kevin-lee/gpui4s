use super::dialog::{OpenOptions, PathKind, SaveOptions};
use super::drawing::{MIN_PAINT_SIZE, Paint};
use super::error::{CodeKind, ProtocolError};
use super::event::Modifiers;
use super::image::{ImageSource, ImageStyle};
use super::layer::Layer;
use super::menu::Menu;
use super::motion::{Animation, Transition};
use super::number::{
    ChildIndex, ImageId, NodeId, Pixels, RequestId, RowCount, RowIndex, TextRevision, WindowId,
};
use super::reader::{Read, Reader, Result};
use super::style::{
    AbsoluteLength, MIN_STYLE_PROPERTY_SIZE, StyleProperty, StylePropertyName, StyleState,
    coded_enum,
};

coded_enum! {
    /// What a node of the retained tree is.
    NodeKind (NodeKind) {
        Div = 0,
        Text = 1,
        /// An image with its own colors.
        Img = 2,
        /// The shape of an SVG image in the text color.
        Svg = 3,
        /// A field with one line of text that a person can change.
        TextField = 4,
        /// A container that scrolls and has only the rows near its view.
        VirtualList = 5,
        /// It shows the drawing that Scala makes for its size.
        Canvas = 6,
    }
}

coded_enum! {
    /// Why Scala gives a text to a text field.
    TextUpdate (TextUpdate) {
        /// The answer to a change of a person. The person can still undo the earlier changes.
        Correct = 0,
        /// A new text, for example an empty one after the app used the old one. The person cannot undo
        /// it, because the old text can belong to something else.
        Replace = 1,
    }
}

/// Makes the enum of the kinds of events, with one bit of the mask for each kind.
macro_rules! event_kinds {
    ($($(#[$doc:meta])* $name:ident = $bit:literal,)*) => {
        /// The kind of event that a node can listen to.
        #[derive(Debug, Clone, Copy, PartialEq, Eq)]
        pub enum EventKind {
            $($(#[$doc])* $name,)*
        }

        impl EventKind {
            pub const ALL: &'static [EventKind] = &[$(EventKind::$name,)*];

            fn bit(self) -> u32 {
                match self {
                    $(EventKind::$name => 1 << $bit,)*
                }
            }
        }

        /// The bits of all kinds.
        const KNOWN_LISTENERS: u32 = $((1 << $bit) |)* 0;
    };
}

event_kinds! {
    Click = 0,
    MouseDown = 1,
    MouseUp = 2,
    MouseMove = 3,
    /// The mouse enters the node or leaves it.
    Hover = 4,
    Scroll = 5,
    KeyDown = 6,
    KeyUp = 7,
    /// The node gets the focus of the keyboard.
    Focus = 8,
    /// The node loses the focus of the keyboard.
    Blur = 9,
    /// A person pressed Escape or a mouse button outside a popup.
    Dismiss = 10,
}

/// The kinds of events that a node listens to, with one bit for each kind.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Listeners(u32);

impl Listeners {
    pub fn new(events: &[EventKind]) -> Self {
        Self(events.iter().fold(0, |mask, event| mask | event.bit()))
    }

    pub fn contains(self, event: EventKind) -> bool {
        self.0 & event.bit() != 0
    }

    pub fn mask(self) -> u32 {
        self.0
    }
}

impl Read for Listeners {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        let mask = reader.u32()?;
        match mask & !KNOWN_LISTENERS {
            0 => Ok(Self(mask)),
            unknown => Err(ProtocolError::UnknownCode {
                kind: CodeKind::Listeners,
                code: unknown,
                position,
            }),
        }
    }
}

/// If a node can have the focus of the keyboard.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Focusability {
    #[default]
    NotFocusable,
    /// A click and a command can give the focus to the node, and the Tab key does not.
    Focusable,
    /// The Tab key can give the focus to the node too. A node with a smaller index comes first, and
    /// nodes with the same index have the order of the tree.
    TabStop { index: i32 },
}

/// The first byte of a [`Focusability`].
pub(super) mod focusability {
    pub const NOT_FOCUSABLE: u8 = 0;
    pub const FOCUSABLE: u8 = 1;
    pub const TAB_STOP: u8 = 2;
}

impl Read for Focusability {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        match reader.u8()? {
            focusability::NOT_FOCUSABLE => Ok(Focusability::NotFocusable),
            focusability::FOCUSABLE => Ok(Focusability::Focusable),
            focusability::TAB_STOP => Ok(Focusability::TabStop {
                index: reader.i32()?,
            }),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::Focusability,
                code: u32::from(code),
                position,
            }),
        }
    }
}

/// How a new window looks. The size is the size of the window content.
#[derive(Debug, Clone, PartialEq)]
pub struct WindowOptions {
    pub title: String,
    pub width: Pixels,
    pub height: Pixels,
    /// A person cannot make the window smaller.
    pub minimum: Option<WindowSize>,
}

/// The size of the content of a window.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WindowSize {
    pub width: Pixels,
    pub height: Pixels,
}

coded_enum! {
    /// What the close button of a window does. `Main` closes the window, after the question before a close when one
    /// is set. `Extra` asks Scala with `WindowCloseRequested`, and the window stays open until Scala closes it.
    WindowRole (WindowRole) {
        Main = 0,
        Extra = 1,
    }
}

impl Read for WindowSize {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(WindowSize {
            width: Pixels::read(reader)?,
            height: Pixels::read(reader)?,
        })
    }
}

/// The question that a person gets before the app closes while work is not done, with the labels of
/// its 2 buttons.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CloseQuestion {
    pub message: String,
    pub detail: String,
    pub wait_label: String,
    pub quit_label: String,
}

/// A key with the keys that a person must hold for it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Shortcut {
    /// The name that GPUI gives to the key.
    pub key: String,
    pub modifiers: Modifiers,
    /// The Command key on macOS, and the Control key on the other platforms.
    pub secondary: bool,
}

impl Shortcut {
    /// The bit after the ones of [`Modifiers`].
    pub(super) const SECONDARY: u8 = 1 << 5;
}

/// The keys of an action. A node handles an action by its name.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct KeyBinding {
    pub shortcut: Shortcut,
    pub action: String,
}

/// The empty key, the byte of the modifiers and the empty name.
const MIN_KEY_BINDING_SIZE: usize = 9;

impl Read for KeyBinding {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let key = reader.string()?;
        let position = reader.position();
        let mask = reader.u8()?;
        let unknown = mask & !(Modifiers::KNOWN | Shortcut::SECONDARY);
        if unknown != 0 {
            return Err(ProtocolError::UnknownCode {
                kind: CodeKind::Modifiers,
                code: u32::from(unknown),
                position,
            });
        }
        Ok(KeyBinding {
            shortcut: Shortcut {
                key,
                modifiers: Modifiers::from_mask(mask),
                secondary: mask & Shortcut::SECONDARY != 0,
            },
            action: reader.string()?,
        })
    }
}

/// A message from Scala to the shim.
#[derive(Debug, Clone, PartialEq)]
pub enum Command {
    CreateNode {
        id: NodeId,
        kind: NodeKind,
    },
    RemoveNode {
        id: NodeId,
    },
    InsertChild {
        parent: NodeId,
        index: ChildIndex,
        child: NodeId,
    },
    MoveChild {
        parent: NodeId,
        from: ChildIndex,
        to: ChildIndex,
    },
    RemoveChild {
        parent: NodeId,
        child: NodeId,
    },
    SetText {
        id: NodeId,
        text: String,
    },
    /// Sets the given properties and keeps the other properties of the node.
    SetStyle {
        id: NodeId,
        state: StyleState,
        properties: Vec<StyleProperty>,
    },
    /// Gives the named properties their default value again.
    ClearStyle {
        id: NodeId,
        state: StyleState,
        properties: Vec<StylePropertyName>,
    },
    /// Replaces the kinds of events that the node listens to.
    SetListeners {
        id: NodeId,
        events: Listeners,
    },
    SetFocusability {
        id: NodeId,
        focusability: Focusability,
    },
    /// Gives the focus of the keyboard to a node that can have it.
    FocusNode {
        id: NodeId,
    },
    /// The node shows this image now. It needs an image that `AddImage` gave before.
    SetImage {
        id: NodeId,
        image: ImageId,
    },
    SetImageStyle {
        id: NodeId,
        style: ImageStyle,
    },
    /// The text that a text field must show. The shim ignores it when a person changed the field after
    /// `revision`, because Scala then answers the newer change too.
    SetFieldText {
        id: NodeId,
        revision: TextRevision,
        update: TextUpdate,
        text: String,
    },
    /// The text that an empty text field shows.
    SetPlaceholder {
        id: NodeId,
        text: String,
    },
    /// Says which row each child of a virtual list is. A change of the children takes this away, so it
    /// comes after them.
    SetRows {
        id: NodeId,
        /// The number of rows of the whole list.
        count: RowCount,
        height: AbsoluteLength,
        /// One index for each child, from the smallest to the largest.
        indexes: Vec<RowIndex>,
    },
    /// Replaces the names of the actions that the node handles.
    SetActions {
        id: NodeId,
        actions: Vec<String>,
    },
    /// Says how a `Div` shows. A popup needs a parent, because it shows next to it.
    SetLayer {
        id: NodeId,
        layer: Layer,
    },
    /// Says how a changed value of the base style moves to its new value. `None` means that it jumps.
    SetTransition {
        id: NodeId,
        transition: Option<Transition>,
    },
    /// Starts an animation, or takes it away. The same animation again changes nothing.
    SetAnimation {
        id: NodeId,
        animation: Option<Animation>,
    },
    /// Says what a person can drag and drop. A node with a kind in `drag` can be dragged, and one with
    /// kinds in `drops` accepts them.
    SetDragDrop {
        id: NodeId,
        drag: Option<String>,
        drops: Vec<String>,
    },
    /// Replaces what a canvas shows.
    SetDrawing {
        id: NodeId,
        paints: Vec<Paint>,
    },
    OpenWindow {
        id: WindowId,
        role: WindowRole,
        options: WindowOptions,
        root_node: NodeId,
    },
    CloseWindow {
        id: WindowId,
    },
    SetWindowTitle {
        id: WindowId,
        title: String,
    },
    /// Puts the window before the other ones of the app, and gives it the keyboard.
    BringWindowToFront {
        id: WindowId,
    },
    /// Ends the app at once, also while a question is set.
    Quit,
    /// From now on, a close shows this question. It replaces an earlier one.
    SetCloseQuestion {
        question: CloseQuestion,
    },
    /// From now on, a close shows no question.
    ClearCloseQuestion,
    /// Shows the question now, as a click on the close button does. It needs a question.
    AskBeforeQuit,
    /// Gives an image to the shim. Many nodes can show it, and its bytes cross only here.
    AddImage {
        id: ImageId,
        source: ImageSource,
    },
    /// The shim forgets the image and its decoded pixels. A node that has it shows an empty place.
    RemoveImage {
        id: ImageId,
    },
    WriteClipboard {
        text: String,
    },
    /// The event `ClipboardRead` has the answer.
    ReadClipboard {
        request: RequestId,
    },
    /// Replaces the key bindings of the app.
    SetKeyBindings {
        bindings: Vec<KeyBinding>,
    },
    /// Replaces the menus in the menu bar of the platform. A platform with no menu bar ignores it.
    SetMenus {
        menus: Vec<Menu>,
    },
    /// Shows the dialog that opens files or folders. The event `FilesChosen` has the answer for files, and `PathsChosen`
    /// the one for folders.
    ChoosePaths {
        request: RequestId,
        kind: PathKind,
        options: OpenOptions,
    },
    /// Shows the dialog for the place of a new file. The event `PathsChosen` has the answer, with at most
    /// 1 path.
    ChooseSavePath {
        request: RequestId,
        options: SaveOptions,
    },
}

/// The operation codes of the commands.
pub(super) mod code {
    pub const CREATE_NODE: u16 = 0x0001;
    pub const REMOVE_NODE: u16 = 0x0002;
    pub const INSERT_CHILD: u16 = 0x0003;
    pub const MOVE_CHILD: u16 = 0x0004;
    pub const REMOVE_CHILD: u16 = 0x0005;
    pub const SET_TEXT: u16 = 0x0010;
    pub const SET_STYLE: u16 = 0x0011;
    pub const CLEAR_STYLE: u16 = 0x0012;
    pub const SET_LISTENERS: u16 = 0x0013;
    pub const SET_FOCUSABILITY: u16 = 0x0014;
    pub const FOCUS_NODE: u16 = 0x0015;
    pub const SET_IMAGE: u16 = 0x0016;
    pub const SET_IMAGE_STYLE: u16 = 0x0017;
    pub const SET_FIELD_TEXT: u16 = 0x0018;
    pub const SET_PLACEHOLDER: u16 = 0x0019;
    pub const SET_ROWS: u16 = 0x001a;
    pub const SET_ACTIONS: u16 = 0x001b;
    pub const SET_LAYER: u16 = 0x001c;
    pub const SET_TRANSITION: u16 = 0x001d;
    pub const SET_ANIMATION: u16 = 0x001e;
    pub const SET_DRAG_DROP: u16 = 0x001f;
    pub const OPEN_WINDOW: u16 = 0x0020;
    pub const CLOSE_WINDOW: u16 = 0x0021;
    pub const SET_WINDOW_TITLE: u16 = 0x0022;
    pub const BRING_WINDOW_TO_FRONT: u16 = 0x0023;
    pub const QUIT: u16 = 0x0030;
    pub const SET_CLOSE_QUESTION: u16 = 0x0031;
    pub const CLEAR_CLOSE_QUESTION: u16 = 0x0032;
    pub const ASK_BEFORE_QUIT: u16 = 0x0033;
    pub const ADD_IMAGE: u16 = 0x0040;
    pub const REMOVE_IMAGE: u16 = 0x0041;
    pub const WRITE_CLIPBOARD: u16 = 0x0050;
    pub const READ_CLIPBOARD: u16 = 0x0051;
    pub const SET_KEY_BINDINGS: u16 = 0x0060;
    pub const SET_MENUS: u16 = 0x0061;
    pub const SET_DRAWING: u16 = 0x0070;
    pub const CHOOSE_PATHS: u16 = 0x0080;
    pub const CHOOSE_SAVE_PATH: u16 = 0x0081;
}

impl Command {
    /// Reads the payload of the message with the operation code `code`. `None` means that this
    /// version does not know the code.
    pub(super) fn read(code: u16, reader: &mut Reader<'_>) -> Result<Option<Self>> {
        // Rust evaluates the fields of a struct expression in the order in which they are written.
        let command = match code {
            code::CREATE_NODE => Command::CreateNode {
                id: NodeId::read(reader)?,
                kind: NodeKind::read(reader)?,
            },
            code::REMOVE_NODE => Command::RemoveNode {
                id: NodeId::read(reader)?,
            },
            code::INSERT_CHILD => Command::InsertChild {
                parent: NodeId::read(reader)?,
                index: ChildIndex::read(reader)?,
                child: NodeId::read(reader)?,
            },
            code::MOVE_CHILD => Command::MoveChild {
                parent: NodeId::read(reader)?,
                from: ChildIndex::read(reader)?,
                to: ChildIndex::read(reader)?,
            },
            code::REMOVE_CHILD => Command::RemoveChild {
                parent: NodeId::read(reader)?,
                child: NodeId::read(reader)?,
            },
            code::SET_TEXT => Command::SetText {
                id: NodeId::read(reader)?,
                text: reader.string()?,
            },
            code::SET_STYLE => Command::SetStyle {
                id: NodeId::read(reader)?,
                state: StyleState::read(reader)?,
                properties: reader.list(MIN_STYLE_PROPERTY_SIZE)?,
            },
            code::CLEAR_STYLE => Command::ClearStyle {
                id: NodeId::read(reader)?,
                state: StyleState::read(reader)?,
                properties: reader.list(1)?,
            },
            code::SET_LISTENERS => Command::SetListeners {
                id: NodeId::read(reader)?,
                events: Listeners::read(reader)?,
            },
            code::SET_FOCUSABILITY => Command::SetFocusability {
                id: NodeId::read(reader)?,
                focusability: Focusability::read(reader)?,
            },
            code::FOCUS_NODE => Command::FocusNode {
                id: NodeId::read(reader)?,
            },
            code::SET_IMAGE => Command::SetImage {
                id: NodeId::read(reader)?,
                image: ImageId::read(reader)?,
            },
            code::SET_IMAGE_STYLE => Command::SetImageStyle {
                id: NodeId::read(reader)?,
                style: ImageStyle::read(reader)?,
            },
            code::SET_FIELD_TEXT => Command::SetFieldText {
                id: NodeId::read(reader)?,
                revision: TextRevision::read(reader)?,
                update: TextUpdate::read(reader)?,
                text: reader.string()?,
            },
            code::SET_PLACEHOLDER => Command::SetPlaceholder {
                id: NodeId::read(reader)?,
                text: reader.string()?,
            },
            code::SET_ROWS => Command::SetRows {
                id: NodeId::read(reader)?,
                count: RowCount::read(reader)?,
                height: AbsoluteLength::read(reader)?,
                indexes: reader.list(4)?,
            },
            code::SET_ACTIONS => Command::SetActions {
                id: NodeId::read(reader)?,
                actions: reader.list(4)?,
            },
            code::SET_LAYER => Command::SetLayer {
                id: NodeId::read(reader)?,
                layer: Layer::read(reader)?,
            },
            code::SET_TRANSITION => Command::SetTransition {
                id: NodeId::read(reader)?,
                transition: Read::read(reader)?,
            },
            code::SET_ANIMATION => Command::SetAnimation {
                id: NodeId::read(reader)?,
                animation: Read::read(reader)?,
            },
            code::SET_DRAG_DROP => Command::SetDragDrop {
                id: NodeId::read(reader)?,
                drag: Read::read(reader)?,
                drops: reader.list(4)?,
            },
            code::SET_DRAWING => Command::SetDrawing {
                id: NodeId::read(reader)?,
                paints: reader.list(MIN_PAINT_SIZE)?,
            },
            code::OPEN_WINDOW => Command::OpenWindow {
                id: WindowId::read(reader)?,
                role: WindowRole::read(reader)?,
                options: WindowOptions {
                    title: reader.string()?,
                    width: Pixels::read(reader)?,
                    height: Pixels::read(reader)?,
                    minimum: Read::read(reader)?,
                },
                root_node: NodeId::read(reader)?,
            },
            code::CLOSE_WINDOW => Command::CloseWindow {
                id: WindowId::read(reader)?,
            },
            code::SET_WINDOW_TITLE => Command::SetWindowTitle {
                id: WindowId::read(reader)?,
                title: reader.string()?,
            },
            code::BRING_WINDOW_TO_FRONT => Command::BringWindowToFront {
                id: WindowId::read(reader)?,
            },
            code::QUIT => Command::Quit,
            code::SET_CLOSE_QUESTION => Command::SetCloseQuestion {
                question: CloseQuestion {
                    message: reader.string()?,
                    detail: reader.string()?,
                    wait_label: reader.string()?,
                    quit_label: reader.string()?,
                },
            },
            code::CLEAR_CLOSE_QUESTION => Command::ClearCloseQuestion,
            code::ASK_BEFORE_QUIT => Command::AskBeforeQuit,
            code::ADD_IMAGE => Command::AddImage {
                id: ImageId::read(reader)?,
                source: ImageSource::read(reader)?,
            },
            code::REMOVE_IMAGE => Command::RemoveImage {
                id: ImageId::read(reader)?,
            },
            code::WRITE_CLIPBOARD => Command::WriteClipboard {
                text: reader.string()?,
            },
            code::READ_CLIPBOARD => Command::ReadClipboard {
                request: RequestId::read(reader)?,
            },
            code::SET_KEY_BINDINGS => Command::SetKeyBindings {
                bindings: reader.list(MIN_KEY_BINDING_SIZE)?,
            },
            code::SET_MENUS => Command::SetMenus {
                menus: reader.list(Menu::MIN_SIZE)?,
            },
            code::CHOOSE_PATHS => Command::ChoosePaths {
                request: RequestId::read(reader)?,
                kind: PathKind::read(reader)?,
                options: OpenOptions::read(reader)?,
            },
            code::CHOOSE_SAVE_PATH => Command::ChooseSavePath {
                request: RequestId::read(reader)?,
                options: SaveOptions::read(reader)?,
            },
            _ => return Ok(None),
        };
        Ok(Some(command))
    }
}
