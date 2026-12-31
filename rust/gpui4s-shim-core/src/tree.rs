//! The retained tree: the nodes and the windows that Scala described with commands.
//!
//! `ReferenceTree` in `gpui4s-testkit` has the same rules, the same order of the checks and the
//! same error texts. The files in `protocol-fixtures/trees/` and the headless tests of
//! `test-gpui4s-runtime` compare the two.
//!
//! The nodes are in a table and not inside each other, so no function needs recursion.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::fmt;
use std::rc::Rc;

use crate::drawing::Drawing;
use crate::protocol::{
    AbsoluteLength, Animation, ChildIndex, CloseQuestion, Command, EventKind, Focusability,
    ImageFormat, ImageId, ImageSource, ImageStyle, KeyBinding, Layer, Listeners, Menu, NodeId,
    NodeKind, OpenOptions, Overflow, PathKind, Pixels, ProtocolError, RequestId, RowCount,
    RowIndex, SaveOptions, StyleProperty, StyleState, TextRevision, TextUpdate, Transition,
    WindowId, WindowOptions, WindowRole, decode_commands,
};

/// Why the tree did not accept a command.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TreeError {
    UnknownNode {
        id: NodeId,
    },
    DuplicateNode {
        id: NodeId,
    },
    /// The command needs a node of a different kind.
    WrongKind {
        id: NodeId,
        expected: NodeKind,
    },
    /// `size` is the number of children that the parent has.
    IndexOutOfRange {
        parent: NodeId,
        index: ChildIndex,
        size: usize,
    },
    /// The node has a parent, or a window shows it, so it cannot be inserted, removed or shown
    /// again.
    NodeInUse {
        id: NodeId,
    },
    NotAChild {
        parent: NodeId,
        child: NodeId,
    },
    /// The parent is the child, or is below the child.
    Cycle {
        parent: NodeId,
        child: NodeId,
    },
    UnknownWindow {
        id: WindowId,
    },
    DuplicateWindow {
        id: WindowId,
    },
    /// `FocusNode` needs a node that can have the focus.
    NotFocusable {
        id: NodeId,
    },
    /// `AskBeforeQuit` needs a question.
    NoCloseQuestion,
    UnknownImage {
        id: ImageId,
    },
    DuplicateImage {
        id: ImageId,
    },
    /// A node of the kind `Svg` needs the bytes of an SVG image.
    NotSvg {
        id: ImageId,
    },
    /// `SetRows` needs no index, or one for each child. Each one must be larger than the one before it
    /// and smaller than the number of rows.
    WrongRows {
        id: NodeId,
    },
}

/// Why a batch changed nothing.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum BatchError {
    NotDecoded(ProtocolError),
    /// The batch has messages that this version does not know. The batch comes from the same version
    /// of gpui4s, so this is an error here.
    UnknownMessages(Vec<u16>),
    Tree(TreeError),
}

/// Scala shows an ID as a signed number.
fn signed(id: u64) -> i64 {
    id as i64
}

impl fmt::Display for TreeError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            TreeError::UnknownNode { id } => {
                write!(formatter, "The node {} does not exist", signed(id.0))
            }
            TreeError::DuplicateNode { id } => {
                write!(formatter, "The node {} exists already", signed(id.0))
            }
            TreeError::WrongKind { id, expected } => {
                write!(formatter, "The node {} is not a {expected:?}", signed(id.0))
            }
            TreeError::IndexOutOfRange {
                parent,
                index,
                size,
            } => write!(
                formatter,
                "The index {} is not valid for the node {}, which has {size} children",
                index.value(),
                signed(parent.0)
            ),
            TreeError::NodeInUse { id } => write!(
                formatter,
                "The node {} has a parent, or a window shows it",
                signed(id.0)
            ),
            TreeError::NotAChild { parent, child } => write!(
                formatter,
                "The node {} is not a child of the node {}",
                signed(child.0),
                signed(parent.0)
            ),
            TreeError::Cycle { parent, child } => write!(
                formatter,
                "The node {} cannot be inside the node {}, which is the same node or is below it",
                signed(child.0),
                signed(parent.0)
            ),
            TreeError::UnknownWindow { id } => {
                write!(formatter, "The window {} does not exist", signed(id.0))
            }
            TreeError::DuplicateWindow { id } => {
                write!(formatter, "The window {} exists already", signed(id.0))
            }
            TreeError::NotFocusable { id } => {
                write!(formatter, "The node {} cannot have the focus", signed(id.0))
            }
            TreeError::NoCloseQuestion => write!(formatter, "No close question is set"),
            TreeError::UnknownImage { id } => {
                write!(formatter, "The image {} does not exist", signed(id.0))
            }
            TreeError::DuplicateImage { id } => {
                write!(formatter, "The image {} exists already", signed(id.0))
            }
            TreeError::NotSvg { id } => write!(
                formatter,
                "The image {} does not have the bytes of an SVG",
                signed(id.0)
            ),
            TreeError::WrongRows { id } => write!(
                formatter,
                "The indexes of the rows are not valid for the children of the node {}",
                signed(id.0)
            ),
        }
    }
}

impl std::error::Error for TreeError {}

impl fmt::Display for BatchError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            BatchError::NotDecoded(error) => error.fmt(formatter),
            BatchError::UnknownMessages(codes) => {
                let codes: Vec<String> = codes.iter().map(u16::to_string).collect();
                write!(
                    formatter,
                    "The batch has messages with these unknown codes: {}",
                    codes.join(", ")
                )
            }
            BatchError::Tree(error) => error.fmt(formatter),
        }
    }
}

impl std::error::Error for BatchError {}

type Result<A> = std::result::Result<A, TreeError>;

/// The properties of one style, in the order of their codes.
pub type StyleTable = BTreeMap<u8, StyleProperty>;

/// The style for each state of a node.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct StateStyles {
    pub base: StyleTable,
    pub hover: StyleTable,
    pub active: StyleTable,
    pub in_focus: StyleTable,
    pub focus: StyleTable,
    pub focus_visible: StyleTable,
    pub drag_over: StyleTable,
}

impl StateStyles {
    fn of_mut(&mut self, state: StyleState) -> &mut StyleTable {
        match state {
            StyleState::Base => &mut self.base,
            StyleState::Hover => &mut self.hover,
            StyleState::Active => &mut self.active,
            StyleState::InFocus => &mut self.in_focus,
            StyleState::Focus => &mut self.focus,
            StyleState::FocusVisible => &mut self.focus_visible,
            StyleState::DragOver => &mut self.drag_over,
        }
    }

    #[cfg(any(test, feature = "test-support"))]
    fn of(&self, state: StyleState) -> &StyleTable {
        match state {
            StyleState::Base => &self.base,
            StyleState::Hover => &self.hover,
            StyleState::Active => &self.active,
            StyleState::InFocus => &self.in_focus,
            StyleState::Focus => &self.focus,
            StyleState::FocusVisible => &self.focus_visible,
            StyleState::DragOver => &self.drag_over,
        }
    }

    fn scroll_axes(&self) -> ScrollAxes {
        self.base
            .values()
            .fold(ScrollAxes::default(), |axes, property| match property {
                StyleProperty::OverflowX(Overflow::Scroll) => ScrollAxes { x: true, ..axes },
                StyleProperty::OverflowY(Overflow::Scroll) => ScrollAxes { y: true, ..axes },
                _ => axes,
            })
    }
}

/// The directions in which a person can scroll the content of a node.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct ScrollAxes {
    pub x: bool,
    pub y: bool,
}

/// What each node has that is not a text.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Frame {
    pub styles: StateStyles,
    pub listeners: Listeners,
    pub focusability: Focusability,
    /// The names of the actions that the node handles.
    pub actions: Vec<String>,
    /// Only a `Div` can have a layer that is not `InLayout`.
    pub layer: Layer,
    /// How a changed value of the base style moves. `None` means that it jumps.
    pub transition: Option<Transition>,
    pub animation: Option<Animation>,
    /// The kind of thing that the node is when a person drags it. `None` means that nobody can drag it.
    pub drag: Option<Rc<str>>,
    /// The kinds of things that a person can drop on the node.
    pub drops: Rc<[String]>,
    /// The node has a click listener, or had one before. It stays `true`, because GPUI ends a press
    /// only on an element that tracks clicks.
    pub tracks_clicks: bool,
    /// GPUI keeps state for the node, or did so before: a press, the mouse over it, a scroll offset,
    /// the focus, or the start of a drag. It stays `true`, so the state is still there when the node needs it again.
    pub has_state: bool,
    /// The node scrolls up and down with every style. Only a virtual list does.
    pub always_scrolls: bool,
}

impl Frame {
    /// A person can scroll the content.
    pub fn scrolls(&self) -> bool {
        self.scroll_axes() != ScrollAxes::default()
    }

    pub fn scroll_axes(&self) -> ScrollAxes {
        let axes = self.styles.scroll_axes();
        ScrollAxes {
            y: axes.y || self.always_scrolls,
            ..axes
        }
    }

    pub fn is_focusable(&self) -> bool {
        self.focusability != Focusability::NotFocusable
    }

    /// Call it after each change of the styles, the listeners or the focusability.
    fn update_state(&mut self) {
        self.tracks_clicks |= self.listeners.contains(EventKind::Click);
        self.has_state |= self.tracks_clicks
            || self.listeners.contains(EventKind::Hover)
            || !self.styles.hover.is_empty()
            || !self.styles.active.is_empty()
            || self.scrolls()
            || self.is_focusable()
            || self.drag.is_some();
    }
}

/// A container.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct DivNode {
    pub frame: Frame,
    pub children: Vec<NodeId>,
}

/// An image with its own colors.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct ImgNode {
    pub frame: Frame,
    /// The image can be gone, and then the node shows an empty place.
    pub image: Option<ImageId>,
    pub style: ImageStyle,
}

/// The shape of an SVG image in the text color.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct SvgNode {
    pub frame: Frame,
    /// The image can be gone, and then the node shows an empty place.
    pub image: Option<ImageId>,
}

/// The text that Scala gave to a text field, and what the shim must know to use it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FieldText {
    pub revision: TextRevision,
    pub update: TextUpdate,
    pub text: String,
}

impl Default for FieldText {
    fn default() -> Self {
        Self {
            revision: TextRevision(0),
            update: TextUpdate::Correct,
            text: String::new(),
        }
    }
}

/// A field with one line of text. What a person typed is not here, because no command says it.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct TextFieldNode {
    pub frame: Frame,
    pub text: FieldText,
    pub placeholder: String,
}

/// Which rows of a virtual list its children are.
#[derive(Debug, Clone, PartialEq)]
pub struct Rows {
    /// The number of rows of the whole list.
    pub count: RowCount,
    pub height: AbsoluteLength,
    /// One index for each child, in the same order. It is empty when the children changed after the
    /// last `SetRows`, and then no row shows.
    pub indexes: Vec<RowIndex>,
}

impl Default for Rows {
    fn default() -> Self {
        Self {
            count: RowCount::default(),
            height: AbsoluteLength::InPixels(Pixels::ZERO),
            indexes: Vec::new(),
        }
    }
}

/// A container that scrolls and has only the rows near its view.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct ListNode {
    pub frame: Frame,
    pub children: Vec<NodeId>,
    pub rows: Rows,
}

/// An element with a drawing.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct CanvasNode {
    pub frame: Frame,
    pub drawing: Drawing,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Node {
    Div(DivNode),
    Text(String),
    Img(ImgNode),
    Svg(SvgNode),
    TextField(TextFieldNode),
    VirtualList(ListNode),
    Canvas(CanvasNode),
}

impl Node {
    fn new(kind: NodeKind) -> Self {
        match kind {
            NodeKind::Div => Node::Div(DivNode::default()),
            NodeKind::Text => Node::Text(String::new()),
            NodeKind::Img => Node::Img(ImgNode {
                // GPUI keeps the place in an animation, and it does so only for an element with an ID.
                frame: Frame {
                    has_state: true,
                    ..Frame::default()
                },
                ..ImgNode::default()
            }),
            NodeKind::Svg => Node::Svg(SvgNode::default()),
            NodeKind::TextField => Node::TextField(TextFieldNode::default()),
            NodeKind::Canvas => Node::Canvas(CanvasNode::default()),
            NodeKind::VirtualList => Node::VirtualList(ListNode {
                frame: Frame {
                    has_state: true,
                    always_scrolls: true,
                    ..Frame::default()
                },
                ..ListNode::default()
            }),
        }
    }

    /// The styles, the listeners and the focusability. A text has none.
    pub fn frame(&self) -> Option<&Frame> {
        match self {
            Node::Div(div) => Some(&div.frame),
            Node::Img(img) => Some(&img.frame),
            Node::Svg(svg) => Some(&svg.frame),
            Node::TextField(field) => Some(&field.frame),
            Node::VirtualList(list) => Some(&list.frame),
            Node::Canvas(canvas) => Some(&canvas.frame),
            Node::Text(_) => None,
        }
    }

    fn frame_mut(&mut self) -> Option<&mut Frame> {
        match self {
            Node::Div(div) => Some(&mut div.frame),
            Node::Img(img) => Some(&mut img.frame),
            Node::Svg(svg) => Some(&mut svg.frame),
            Node::TextField(field) => Some(&mut field.frame),
            Node::VirtualList(list) => Some(&mut list.frame),
            Node::Canvas(canvas) => Some(&mut canvas.frame),
            Node::Text(_) => None,
        }
    }

    fn children(&self) -> &[NodeId] {
        match self {
            Node::Div(div) => &div.children,
            Node::VirtualList(list) => &list.children,
            Node::Text(_) | Node::Img(_) | Node::Svg(_) | Node::TextField(_) | Node::Canvas(_) => {
                &[]
            }
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct WindowNode {
    pub role: WindowRole,
    pub options: WindowOptions,
    pub root: NodeId,
}

/// Something that only GPUI can do, so the tree gives it to the caller.
#[derive(Debug, Clone, PartialEq)]
pub enum WindowTask {
    Open {
        id: WindowId,
    },
    Close {
        id: WindowId,
    },
    SetTitle {
        id: WindowId,
        title: String,
    },
    /// Give the focus of the keyboard to a node.
    Focus {
        id: NodeId,
    },
    BringToFront {
        id: WindowId,
    },
    Quit,
    /// Show the question before a close now.
    Ask,
    /// Forget the decoded pixels of an image that is gone.
    ReleaseImage {
        id: ImageId,
        source: ImageSource,
    },
    WriteClipboard {
        text: String,
    },
    ReadClipboard {
        request: RequestId,
    },
    /// The menus or the keys of their items changed.
    ShowMenus,
    /// A node handles different actions, so an item of the menus can become gray.
    CheckMenus,
    ChoosePaths {
        request: RequestId,
        kind: PathKind,
        options: OpenOptions,
    },
    ChooseSavePath {
        request: RequestId,
        options: SaveOptions,
    },
}

/// What a batch did with the text fields. The caller has the text that a person typed.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum FieldChange {
    Created { id: NodeId },
    TextSet { id: NodeId, text: FieldText },
}

/// What a batch changed.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Changes {
    /// A window can look different now.
    pub redraw: bool,
    /// The windows that show a changed node. It is `None` for an app with at most 1 window.
    pub redraw_windows: Option<HashSet<WindowId>>,
    pub tasks: Vec<WindowTask>,
    pub fields: Vec<FieldChange>,
}

impl Changes {
    /// Adds the task one time for each batch.
    fn add_once(&mut self, task: WindowTask) {
        if !self.tasks.contains(&task) {
            self.tasks.push(task);
        }
    }
}

/// The state of an app as Scala described it.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct RetainedTree {
    nodes: HashMap<NodeId, Node>,
    /// The parent of each node that has one.
    parents: HashMap<NodeId, NodeId>,
    windows: HashMap<WindowId, WindowNode>,
    images: HashMap<ImageId, ImageSource>,
    close_question: Option<CloseQuestion>,
    key_bindings: Vec<KeyBinding>,
    menus: Vec<Menu>,
    quit: bool,
}

/// The values from before a batch. A value is saved before its first change, so a batch copies a
/// node at most one time, also when it adds many children to it.
#[derive(Default)]
struct Saved {
    nodes: HashMap<NodeId, Option<Node>>,
    parents: HashMap<NodeId, Option<NodeId>>,
    windows: HashMap<WindowId, Option<WindowNode>>,
    images: HashMap<ImageId, Option<ImageSource>>,
}

fn restore<K: Eq + std::hash::Hash, V>(table: &mut HashMap<K, V>, saved: HashMap<K, Option<V>>) {
    for (key, value) in saved {
        match value {
            Some(value) => table.insert(key, value),
            None => table.remove(&key),
        };
    }
}

impl RetainedTree {
    pub fn node(&self, id: NodeId) -> Option<&Node> {
        self.nodes.get(&id)
    }

    pub fn image(&self, id: ImageId) -> Option<&ImageSource> {
        self.images.get(&id)
    }

    pub fn window(&self, id: WindowId) -> Option<&WindowNode> {
        self.windows.get(&id)
    }

    /// If the node exists and listens to this kind of event.
    pub fn listens(&self, id: NodeId, event: EventKind) -> bool {
        self.frame(id)
            .is_ok_and(|frame| frame.listeners.contains(event))
    }

    /// If the node exists and can have the focus of the keyboard.
    pub fn is_focusable(&self, id: NodeId) -> bool {
        self.frame(id).is_ok_and(Frame::is_focusable)
    }

    pub fn is_text_field(&self, id: NodeId) -> bool {
        matches!(self.node(id), Some(Node::TextField(_)))
    }

    /// How the node shows. A node that is gone is in the layout.
    pub fn layer(&self, id: NodeId) -> Layer {
        self.frame(id).map(|frame| frame.layer).unwrap_or_default()
    }

    /// The nodes inside a menu that can have the focus, in the order of the tree. The ones in a layer inside
    /// the menu do not belong to it.
    pub fn menu_items(&self, menu: NodeId) -> Vec<NodeId> {
        let mut items = Vec::new();
        let mut waiting: Vec<NodeId> = self.children_of(menu).iter().rev().copied().collect();
        while let Some(id) = waiting.pop() {
            if self.layer(id) == Layer::InLayout {
                if self.is_focusable(id) {
                    items.push(id);
                }
                waiting.extend(self.children_of(id).iter().rev());
            }
        }
        items
    }

    fn children_of(&self, id: NodeId) -> &[NodeId] {
        self.node(id).map_or(&[], Node::children)
    }

    /// GPUI keeps the time that the mouse is over the parent of a tooltip, so the parent needs state.
    fn track_tooltip(&mut self, id: NodeId, saved: &mut Saved) -> Result<()> {
        let parent = self.parents.get(&id).copied();
        match parent.filter(|_| self.layer(id) == Layer::Tooltip) {
            Some(parent) => {
                self.frame_mut(parent, saved)?.has_state = true;
                Ok(())
            }
            None => Ok(()),
        }
    }

    /// The child of `parent` that is this node or has it inside.
    pub fn child_with(&self, parent: NodeId, id: NodeId) -> Option<NodeId> {
        std::iter::once(id)
            .chain(self.ancestors(id))
            .find(|id| self.parents.get(id) == Some(&parent))
    }

    /// The nodes around a node, from its parent to the root.
    pub fn ancestors(&self, id: NodeId) -> impl Iterator<Item = NodeId> {
        std::iter::successors(self.parents.get(&id), |id| self.parents.get(id)).copied()
    }

    /// The window that shows the node.
    pub fn window_of(&self, id: NodeId) -> Option<WindowId> {
        let root = self.ancestors(id).last().unwrap_or(id);
        self.windows
            .iter()
            .find(|(_, window)| window.root == root)
            .map(|(id, _)| *id)
    }

    /// The windows that show one of the nodes. Many nodes have the same parent, so each node needs only the way to a
    /// node that was visited before.
    fn windows_of(&self, nodes: impl Iterator<Item = NodeId>) -> HashSet<WindowId> {
        let mut visited = HashSet::new();
        let mut roots = HashSet::new();
        for node in nodes {
            let mut top = node;
            let is_new = std::iter::once(node).chain(self.ancestors(node)).all(|id| {
                top = id;
                visited.insert(id)
            });
            if is_new {
                roots.insert(top);
            }
        }
        (self.windows.iter())
            .filter(|(_, window)| roots.contains(&window.root))
            .map(|(id, _)| *id)
            .collect()
    }

    /// What a person gets before a close. `None` means that a close needs no question.
    pub fn close_question(&self) -> Option<&CloseQuestion> {
        self.close_question.as_ref()
    }

    pub fn key_bindings(&self) -> &[KeyBinding] {
        &self.key_bindings
    }

    pub fn menus(&self) -> &[Menu] {
        &self.menus
    }

    /// The app got the command `Quit`.
    pub fn has_quit(&self) -> bool {
        self.quit
    }

    /// Decodes a batch and applies it. A batch with an error changes nothing.
    pub fn apply_batch(&mut self, bytes: &[u8]) -> std::result::Result<Changes, BatchError> {
        let batch = decode_commands(bytes).map_err(BatchError::NotDecoded)?;
        if !batch.skipped.is_empty() {
            return Err(BatchError::UnknownMessages(batch.skipped));
        }
        self.apply_all(batch.messages).map_err(BatchError::Tree)
    }

    /// Applies all commands, or none of them when one has an error.
    pub fn apply_all(&mut self, commands: Vec<Command>) -> Result<Changes> {
        let mut saved = Saved::default();
        let had_quit = self.quit;
        let old_question = self.close_question.clone();
        let old_bindings = commands
            .iter()
            .any(|command| matches!(command, Command::SetKeyBindings { .. }))
            .then(|| self.key_bindings.clone());
        let old_menus = commands
            .iter()
            .any(|command| matches!(command, Command::SetMenus { .. }))
            .then(|| self.menus.clone());
        let mut changes = Changes::default();
        for command in commands {
            if let Err(error) = self.apply(command, &mut saved, &mut changes) {
                restore(&mut self.nodes, saved.nodes);
                restore(&mut self.parents, saved.parents);
                restore(&mut self.windows, saved.windows);
                restore(&mut self.images, saved.images);
                self.quit = had_quit;
                self.close_question = old_question;
                if let Some(bindings) = old_bindings {
                    self.key_bindings = bindings;
                }
                if let Some(menus) = old_menus {
                    self.menus = menus;
                }
                return Err(error);
            }
        }
        if changes.redraw && self.windows.len() > 1 {
            changes.redraw_windows = Some(self.windows_of(saved.nodes.keys().copied()));
        }
        Ok(changes)
    }

    /// Each case makes all its checks before its first change.
    fn apply(&mut self, command: Command, saved: &mut Saved, changes: &mut Changes) -> Result<()> {
        match command {
            Command::CreateNode { id, kind } => {
                if self.nodes.contains_key(&id) {
                    return Err(TreeError::DuplicateNode { id });
                }
                self.save_node(id, saved);
                self.nodes.insert(id, Node::new(kind));
                if kind == NodeKind::TextField {
                    changes.fields.push(FieldChange::Created { id });
                }
            }
            Command::RemoveNode { id } => {
                self.existing(id)?;
                self.free(id)?;
                let mut waiting = vec![id];
                while let Some(id) = waiting.pop() {
                    self.save_node(id, saved);
                    self.save_parent(id, saved);
                    self.parents.remove(&id);
                    if let Some(node) = self.nodes.remove(&id) {
                        waiting.extend(node.children());
                    }
                }
            }
            Command::InsertChild {
                parent,
                index,
                child,
            } => {
                let size = self.container(parent)?.len();
                self.existing(child)?;
                if self.is_inside(child, parent) {
                    return Err(TreeError::Cycle { parent, child });
                }
                self.free(child)?;
                let at = check_index(parent, index, size, size + 1)?;
                self.save_parent(child, saved);
                self.children_mut(parent, saved)?.insert(at, child);
                self.parents.insert(child, parent);
                self.track_tooltip(child, saved)?;
                changes.redraw = true;
            }
            Command::MoveChild { parent, from, to } => {
                let size = self.container(parent)?.len();
                let from = check_index(parent, from, size, size)?;
                let to = check_index(parent, to, size, size)?;
                let children = self.children_mut(parent, saved)?;
                let child = children.remove(from);
                children.insert(to, child);
                changes.redraw = true;
            }
            Command::RemoveChild { parent, child } => {
                let children = self.container(parent)?;
                self.existing(child)?;
                let at = children
                    .iter()
                    .position(|id| *id == child)
                    .ok_or(TreeError::NotAChild { parent, child })?;
                self.save_parent(child, saved);
                self.children_mut(parent, saved)?.remove(at);
                self.parents.remove(&child);
                changes.redraw = true;
            }
            Command::SetText { id, text } => {
                match self.existing(id)? {
                    Node::Text(_) => (),
                    Node::Div(_)
                    | Node::Img(_)
                    | Node::Svg(_)
                    | Node::TextField(_)
                    | Node::VirtualList(_)
                    | Node::Canvas(_) => {
                        return Err(TreeError::WrongKind {
                            id,
                            expected: NodeKind::Text,
                        });
                    }
                }
                self.save_node(id, saved);
                self.nodes.insert(id, Node::Text(text));
                changes.redraw = true;
            }
            Command::SetStyle {
                id,
                state,
                properties,
            } => {
                let frame = self.frame_mut(id, saved)?;
                let style = frame.styles.of_mut(state);
                for property in properties {
                    style.insert(property.name().code(), property);
                }
                frame.update_state();
                changes.redraw = true;
            }
            Command::ClearStyle {
                id,
                state,
                properties,
            } => {
                let style = self.frame_mut(id, saved)?.styles.of_mut(state);
                for name in properties {
                    style.remove(&name.code());
                }
                changes.redraw = true;
            }
            Command::SetListeners { id, events } => {
                let frame = self.frame_mut(id, saved)?;
                frame.listeners = events;
                frame.update_state();
                changes.redraw = true;
            }
            Command::SetFocusability { id, focusability } => {
                let frame = self.frame_mut(id, saved)?;
                frame.focusability = focusability;
                frame.update_state();
                changes.redraw = true;
            }
            Command::FocusNode { id } => {
                if !self.frame(id)?.is_focusable() {
                    return Err(TreeError::NotFocusable { id });
                }
                changes.tasks.push(WindowTask::Focus { id });
            }
            Command::SetImage { id, image } => {
                let needs_svg = match self.existing(id)? {
                    Node::Img(_) => false,
                    Node::Svg(_) => true,
                    Node::Div(_)
                    | Node::Text(_)
                    | Node::TextField(_)
                    | Node::VirtualList(_)
                    | Node::Canvas(_) => {
                        return Err(TreeError::WrongKind {
                            id,
                            expected: NodeKind::Img,
                        });
                    }
                };
                let source = self.existing_image(image)?;
                let is_svg = matches!(
                    source,
                    ImageSource::Bytes {
                        format: ImageFormat::Svg,
                        ..
                    }
                );
                if needs_svg && !is_svg {
                    return Err(TreeError::NotSvg { id: image });
                }
                self.save_node(id, saved);
                match self.nodes.get_mut(&id) {
                    Some(Node::Img(img)) => img.image = Some(image),
                    Some(Node::Svg(svg)) => svg.image = Some(image),
                    Some(
                        Node::Div(_)
                        | Node::Text(_)
                        | Node::TextField(_)
                        | Node::VirtualList(_)
                        | Node::Canvas(_),
                    )
                    | None => (),
                }
                changes.redraw = true;
            }
            Command::SetImageStyle { id, style } => {
                match self.existing(id)? {
                    Node::Img(_) => (),
                    Node::Div(_)
                    | Node::Text(_)
                    | Node::Svg(_)
                    | Node::TextField(_)
                    | Node::VirtualList(_)
                    | Node::Canvas(_) => {
                        return Err(TreeError::WrongKind {
                            id,
                            expected: NodeKind::Img,
                        });
                    }
                }
                self.save_node(id, saved);
                if let Some(Node::Img(img)) = self.nodes.get_mut(&id) {
                    img.style = style;
                }
                changes.redraw = true;
            }
            Command::AddImage { id, source } => {
                if self.images.contains_key(&id) {
                    return Err(TreeError::DuplicateImage { id });
                }
                self.save_image(id, saved);
                self.images.insert(id, source);
            }
            Command::RemoveImage { id } => {
                self.existing_image(id)?;
                self.save_image(id, saved);
                if let Some(source) = self.images.remove(&id) {
                    changes.tasks.push(WindowTask::ReleaseImage { id, source });
                }
                // GPUI frees the graphics memory of an image when it draws the next frame.
                changes.redraw = true;
            }
            Command::SetFieldText {
                id,
                revision,
                update,
                text,
            } => {
                let text = FieldText {
                    revision,
                    update,
                    text,
                };
                self.field_mut(id, saved)?.text.clone_from(&text);
                changes.fields.push(FieldChange::TextSet { id, text });
                changes.redraw = true;
            }
            Command::SetPlaceholder { id, text } => {
                self.field_mut(id, saved)?.placeholder = text;
                changes.redraw = true;
            }
            Command::SetRows {
                id,
                count,
                height,
                indexes,
            } => {
                let size = self.list(id)?.children.len();
                let fits = indexes.is_empty() || indexes.len() == size;
                let ascends = indexes
                    .windows(2)
                    .all(|pair| pair[0].value() < pair[1].value());
                let is_in_list = indexes
                    .last()
                    .is_none_or(|last| last.value() < count.value());
                if !(fits && ascends && is_in_list) {
                    return Err(TreeError::WrongRows { id });
                }
                self.save_node(id, saved);
                if let Some(Node::VirtualList(list)) = self.nodes.get_mut(&id) {
                    list.rows = Rows {
                        count,
                        height,
                        indexes,
                    };
                }
                changes.redraw = true;
            }
            Command::SetActions { id, actions } => {
                self.frame_mut(id, saved)?.actions = actions;
                if !self.menus.is_empty() {
                    changes.add_once(WindowTask::CheckMenus);
                }
            }
            Command::SetLayer { id, layer } => {
                if !matches!(self.existing(id)?, Node::Div(_)) {
                    return Err(TreeError::WrongKind {
                        id,
                        expected: NodeKind::Div,
                    });
                }
                self.frame_mut(id, saved)?.layer = layer;
                self.track_tooltip(id, saved)?;
                changes.redraw = true;
            }
            Command::SetTransition { id, transition } => {
                self.frame_mut(id, saved)?.transition = transition;
                changes.redraw = true;
            }
            Command::SetAnimation { id, animation } => {
                self.frame_mut(id, saved)?.animation = animation;
                changes.redraw = true;
            }
            Command::SetDragDrop { id, drag, drops } => {
                let frame = self.frame_mut(id, saved)?;
                frame.drag = drag.map(Rc::from);
                frame.drops = drops.into();
                frame.update_state();
                changes.redraw = true;
            }
            Command::SetDrawing { id, paints } => {
                if !matches!(self.existing(id)?, Node::Canvas(_)) {
                    return Err(TreeError::WrongKind {
                        id,
                        expected: NodeKind::Canvas,
                    });
                }
                self.save_node(id, saved);
                if let Some(Node::Canvas(canvas)) = self.nodes.get_mut(&id) {
                    canvas.drawing = paints.into();
                }
                changes.redraw = true;
            }
            Command::SetKeyBindings { bindings } => {
                self.key_bindings = bindings;
                // The items of the menus show their keys.
                if !self.menus.is_empty() {
                    changes.add_once(WindowTask::ShowMenus);
                }
            }
            Command::SetMenus { menus } => {
                self.menus = menus;
                changes.add_once(WindowTask::ShowMenus);
            }
            Command::ChoosePaths {
                request,
                kind,
                options,
            } => changes.tasks.push(WindowTask::ChoosePaths {
                request,
                kind,
                options,
            }),
            Command::ChooseSavePath { request, options } => {
                (changes.tasks).push(WindowTask::ChooseSavePath { request, options });
            }
            Command::WriteClipboard { text } => {
                changes.tasks.push(WindowTask::WriteClipboard { text });
            }
            Command::ReadClipboard { request } => {
                changes.tasks.push(WindowTask::ReadClipboard { request });
            }
            Command::OpenWindow {
                id,
                role,
                options,
                root_node,
            } => {
                self.existing(root_node)?;
                self.free(root_node)?;
                if self.windows.contains_key(&id) {
                    return Err(TreeError::DuplicateWindow { id });
                }
                self.save_window(id, saved);
                self.windows.insert(
                    id,
                    WindowNode {
                        role,
                        options,
                        root: root_node,
                    },
                );
                changes.tasks.push(WindowTask::Open { id });
            }
            Command::CloseWindow { id } => {
                self.existing_window(id)?;
                self.save_window(id, saved);
                self.windows.remove(&id);
                changes.tasks.push(WindowTask::Close { id });
            }
            Command::SetWindowTitle { id, title } => {
                self.existing_window(id)?;
                self.save_window(id, saved);
                if let Some(window) = self.windows.get_mut(&id) {
                    window.options.title.clone_from(&title);
                }
                changes.tasks.push(WindowTask::SetTitle { id, title });
            }
            Command::BringWindowToFront { id } => {
                self.existing_window(id)?;
                changes.tasks.push(WindowTask::BringToFront { id });
            }
            Command::Quit => {
                self.quit = true;
                changes.tasks.push(WindowTask::Quit);
            }
            Command::SetCloseQuestion { question } => self.close_question = Some(question),
            Command::ClearCloseQuestion => self.close_question = None,
            Command::AskBeforeQuit => {
                if self.close_question.is_none() {
                    return Err(TreeError::NoCloseQuestion);
                }
                changes.tasks.push(WindowTask::Ask);
            }
        }
        Ok(())
    }

    fn save_node(&self, id: NodeId, saved: &mut Saved) {
        saved
            .nodes
            .entry(id)
            .or_insert_with(|| self.nodes.get(&id).cloned());
    }

    fn save_parent(&self, id: NodeId, saved: &mut Saved) {
        saved
            .parents
            .entry(id)
            .or_insert_with(|| self.parents.get(&id).copied());
    }

    fn save_window(&self, id: WindowId, saved: &mut Saved) {
        saved
            .windows
            .entry(id)
            .or_insert_with(|| self.windows.get(&id).cloned());
    }

    fn save_image(&self, id: ImageId, saved: &mut Saved) {
        saved
            .images
            .entry(id)
            .or_insert_with(|| self.images.get(&id).cloned());
    }

    fn existing_image(&self, id: ImageId) -> Result<&ImageSource> {
        self.images.get(&id).ok_or(TreeError::UnknownImage { id })
    }

    /// What a node has that is not a text.
    fn frame(&self, id: NodeId) -> Result<&Frame> {
        self.existing(id)?.frame().ok_or(TreeError::WrongKind {
            id,
            expected: NodeKind::Div,
        })
    }

    /// Gives a frame to change, and saves its node first.
    fn frame_mut(&mut self, id: NodeId, saved: &mut Saved) -> Result<&mut Frame> {
        self.frame(id)?;
        self.save_node(id, saved);
        self.nodes
            .get_mut(&id)
            .and_then(Node::frame_mut)
            .ok_or(TreeError::UnknownNode { id })
    }

    fn existing(&self, id: NodeId) -> Result<&Node> {
        self.nodes.get(&id).ok_or(TreeError::UnknownNode { id })
    }

    fn existing_window(&self, id: WindowId) -> Result<&WindowNode> {
        self.windows.get(&id).ok_or(TreeError::UnknownWindow { id })
    }

    /// The children of a node that can have some.
    fn container(&self, id: NodeId) -> Result<&[NodeId]> {
        match self.existing(id)? {
            Node::Div(div) => Ok(&div.children),
            Node::VirtualList(list) => Ok(&list.children),
            Node::Text(_) | Node::Img(_) | Node::Svg(_) | Node::TextField(_) | Node::Canvas(_) => {
                Err(TreeError::WrongKind {
                    id,
                    expected: NodeKind::Div,
                })
            }
        }
    }

    /// Gives the children to change, and saves their parent first. The rows of a virtual list have no
    /// index after that, until the next `SetRows`.
    fn children_mut(&mut self, id: NodeId, saved: &mut Saved) -> Result<&mut Vec<NodeId>> {
        self.container(id)?;
        self.save_node(id, saved);
        match self.nodes.get_mut(&id) {
            Some(Node::Div(div)) => Ok(&mut div.children),
            Some(Node::VirtualList(list)) => {
                list.rows.indexes.clear();
                Ok(&mut list.children)
            }
            Some(
                Node::Text(_) | Node::Img(_) | Node::Svg(_) | Node::TextField(_) | Node::Canvas(_),
            )
            | None => Err(TreeError::UnknownNode { id }),
        }
    }

    fn list(&self, id: NodeId) -> Result<&ListNode> {
        match self.existing(id)? {
            Node::VirtualList(list) => Ok(list),
            Node::Div(_)
            | Node::Text(_)
            | Node::Img(_)
            | Node::Svg(_)
            | Node::TextField(_)
            | Node::Canvas(_) => Err(TreeError::WrongKind {
                id,
                expected: NodeKind::VirtualList,
            }),
        }
    }

    /// Gives a text field to change, and saves it first.
    fn field_mut(&mut self, id: NodeId, saved: &mut Saved) -> Result<&mut TextFieldNode> {
        let wrong_kind = TreeError::WrongKind {
            id,
            expected: NodeKind::TextField,
        };
        self.existing(id)?;
        if self.is_text_field(id) {
            self.save_node(id, saved);
        }
        match self.nodes.get_mut(&id) {
            Some(Node::TextField(field)) => Ok(field),
            Some(
                Node::Div(_)
                | Node::Text(_)
                | Node::Img(_)
                | Node::Svg(_)
                | Node::VirtualList(_)
                | Node::Canvas(_),
            )
            | None => Err(wrong_kind),
        }
    }

    /// Accepts only a node with no parent that no window shows.
    fn free(&self, id: NodeId) -> Result<()> {
        if self.parents.contains_key(&id) || self.windows.values().any(|window| window.root == id) {
            Err(TreeError::NodeInUse { id })
        } else {
            Ok(())
        }
    }

    /// If `id` is `ancestor`, or is below it. A node with no children has nothing below it, so a
    /// new node needs no walk to the root.
    fn is_inside(&self, ancestor: NodeId, id: NodeId) -> bool {
        let has_children = self
            .nodes
            .get(&ancestor)
            .is_some_and(|node| !node.children().is_empty());
        id == ancestor || (has_children && self.ancestors(id).any(|parent| parent == ancestor))
    }

    /// The commands that make this tree from an empty one, in one fixed order. Two trees are equal
    /// for Scala when their commands are equal. `ReferenceTree` has the same function.
    ///
    /// They do not show [`Frame::tracks_clicks`] and [`Frame::has_state`], and an image of a node
    /// that is gone. A node has a command for the style of a state, except for the base, only when
    /// that style has a property. It has a command for the focusability only when it can have the
    /// focus, one for its actions only when it handles some, one for its drawing only when that is not empty, one for its layer only when it is not in the
    /// layout, one for its drag and drop, one for its transition and one for its animation only when it has them, and one for the style of its image only when that is not the default.
    #[cfg(any(test, feature = "test-support"))]
    pub fn to_commands(&self) -> Vec<Command> {
        let mut ids: Vec<NodeId> = self.nodes.keys().copied().collect();
        ids.sort_by_key(|id| signed(id.0));
        let mut windows: Vec<_> = self.windows.iter().collect();
        windows.sort_by_key(|(id, _)| signed(id.0));
        let mut images: Vec<_> = self.images.iter().collect();
        images.sort_by_key(|(id, _)| signed(id.0));

        let images = images.into_iter().map(|(&id, source)| Command::AddImage {
            id,
            source: source.clone(),
        });
        let content = ids
            .iter()
            .flat_map(|&id| self.commands_of(id, &self.nodes[&id]));
        let children = ids.iter().flat_map(|&parent| {
            let children = self.nodes[&parent].children();
            (0_u32..).zip(children).filter_map(move |(index, &child)| {
                ChildIndex::new(index).map(|index| Command::InsertChild {
                    parent,
                    index,
                    child,
                })
            })
        });
        let rows = ids.iter().filter_map(|&id| match &self.nodes[&id] {
            Node::VirtualList(list) => {
                let Rows {
                    count,
                    height,
                    indexes,
                } = list.rows.clone();
                Some(Command::SetRows {
                    id,
                    count,
                    height,
                    indexes,
                })
            }
            Node::Div(_)
            | Node::Text(_)
            | Node::Img(_)
            | Node::Svg(_)
            | Node::TextField(_)
            | Node::Canvas(_) => None,
        });
        let windows = windows
            .into_iter()
            .map(|(&id, window)| Command::OpenWindow {
                id,
                role: window.role,
                options: window.options.clone(),
                root_node: window.root,
            });
        images
            .chain(content)
            .chain(children)
            .chain(rows)
            .chain(windows)
            .chain(
                self.close_question
                    .clone()
                    .map(|question| Command::SetCloseQuestion { question }),
            )
            .chain(
                (!self.key_bindings.is_empty()).then(|| Command::SetKeyBindings {
                    bindings: self.key_bindings.clone(),
                }),
            )
            .chain((!self.menus.is_empty()).then(|| Command::SetMenus {
                menus: self.menus.clone(),
            }))
            .chain(self.quit.then_some(Command::Quit))
            .collect()
    }

    /// The commands that make a node with no children.
    #[cfg(any(test, feature = "test-support"))]
    fn commands_of(&self, id: NodeId, node: &Node) -> Vec<Command> {
        let set_image = |image: &Option<ImageId>| {
            image
                .filter(|image| self.images.contains_key(image))
                .map(|image| Command::SetImage { id, image })
        };
        let (kind, content) = match node {
            Node::Div(_) => (NodeKind::Div, Vec::new()),
            Node::VirtualList(_) => (NodeKind::VirtualList, Vec::new()),
            Node::Canvas(canvas) => {
                let paints = canvas.drawing.to_vec();
                let content = (!paints.is_empty()).then_some(Command::SetDrawing { id, paints });
                (NodeKind::Canvas, content.into_iter().collect())
            }
            Node::Text(text) => {
                let text = text.clone();
                (NodeKind::Text, vec![Command::SetText { id, text }])
            }
            Node::Img(img) => {
                let style = img.style;
                let has_style = style != ImageStyle::default();
                let style = has_style.then_some(Command::SetImageStyle { id, style });
                let content = set_image(&img.image).into_iter().chain(style).collect();
                (NodeKind::Img, content)
            }
            Node::Svg(svg) => (
                NodeKind::Svg,
                set_image(&svg.image).into_iter().collect::<Vec<_>>(),
            ),
            Node::TextField(field) => {
                let FieldText {
                    revision,
                    update,
                    text,
                } = field.text.clone();
                let text = Command::SetFieldText {
                    id,
                    revision,
                    update,
                    text,
                };
                let placeholder = Command::SetPlaceholder {
                    id,
                    text: field.placeholder.clone(),
                };
                (NodeKind::TextField, vec![text, placeholder])
            }
        };
        let frame = node.frame().into_iter().flat_map(|frame| {
            StyleState::ALL
                .iter()
                .map(|&state| (state, frame.styles.of(state)))
                .filter(|(state, style)| *state == StyleState::Base || !style.is_empty())
                .map(|(state, style)| Command::SetStyle {
                    id,
                    state,
                    properties: style.values().copied().collect(),
                })
                .chain([Command::SetListeners {
                    id,
                    events: frame.listeners,
                }])
                .chain(frame.is_focusable().then_some(Command::SetFocusability {
                    id,
                    focusability: frame.focusability,
                }))
                .chain((!frame.actions.is_empty()).then(|| Command::SetActions {
                    id,
                    actions: frame.actions.clone(),
                }))
                .chain(
                    (frame.layer != Layer::InLayout).then_some(Command::SetLayer {
                        id,
                        layer: frame.layer,
                    }),
                )
                .chain((frame.drag.is_some() || !frame.drops.is_empty()).then(|| {
                    Command::SetDragDrop {
                        id,
                        drag: frame.drag.as_deref().map(str::to_owned),
                        drops: frame.drops.to_vec(),
                    }
                }))
                .chain(frame.transition.map(|transition| Command::SetTransition {
                    id,
                    transition: Some(transition),
                }))
                .chain(
                    (frame.animation.clone()).map(|animation| Command::SetAnimation {
                        id,
                        animation: Some(animation),
                    }),
                )
        });
        std::iter::once(Command::CreateNode { id, kind })
            .chain(frame)
            .chain(content)
            .collect()
    }
}

fn check_index(parent: NodeId, index: ChildIndex, size: usize, limit: usize) -> Result<usize> {
    let at = index.value() as usize;
    if at < limit {
        Ok(at)
    } else {
        Err(TreeError::IndexOutOfRange {
            parent,
            index,
            size,
        })
    }
}

#[cfg(test)]
#[path = "tree_tests.rs"]
mod tests;
