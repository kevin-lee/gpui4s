//! Drag and drop inside the app.
//!
//! GPUI starts a drag when the mouse moves with the left button down, draws a view at the mouse, and ends
//! the drag when the button goes up. The shim gives it a copy of the dragged element as the view.
//!
//! The shim finds the target of a drop itself. GPUI's `on_drop` takes the dragged value before it asks
//! `can_drop`, so an inner element that does not accept the value would keep the drop from the element
//! around it.

use std::rc::Rc;

use gpui::{
    App, AppContext, Context, DragMoveEvent, ExternalPaths, InteractiveElement, IntoElement,
    MouseButton, MouseUpEvent, Pixels, Render, Size, StatefulInteractiveElement, StyleRefinement,
    Window,
};

use crate::element::{EventSink, refined};
use crate::protocol::NodeId;
use crate::tree::{Frame, RetainedTree};

/// What a person sees of the elements below a dragged one.
pub(crate) const COPY_OPACITY: f32 = 0.8;

/// The name of the kind of files that a person drags into the window from another app.
/// `DragType.files` in `gpui4s-core` has the same name.
pub(crate) const FILES: &str = "gpui4s.files";

/// What a person drags now.
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Drag {
    Node(Dragged),
    /// Files from another app.
    Files(Rc<[String]>),
}

/// The value of a drag that starts in the window. GPUI finds the elements for it by its type.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Dragged {
    pub source: NodeId,
    pub kind: Rc<str>,
}

/// If a person can drop this on the node. An element does not accept itself and what it is in.
pub(crate) fn accepts(tree: &RetainedTree, target: NodeId, dragged: &Dragged) -> bool {
    let frame = |id| tree.node(id).and_then(crate::tree::Node::frame);
    let is_same_kind =
        frame(dragged.source).is_some_and(|it| it.drag.as_ref() == Some(&dragged.kind));
    let is_wanted =
        frame(target).is_some_and(|it| it.drops.iter().any(|kind| **kind == *dragged.kind));
    let is_inside =
        target == dragged.source || tree.ancestors(target).any(|id| id == dragged.source);
    is_same_kind && is_wanted && !is_inside
}

/// If a person can drop files from another app on the node.
pub(crate) fn accepts_files(tree: &RetainedTree, target: NodeId) -> bool {
    (tree.node(target).and_then(crate::tree::Node::frame))
        .is_some_and(|frame| frame.drops.iter().any(|kind| **kind == *FILES))
}

/// Makes a target of the element. It needs no state in GPUI.
///
/// GPUI makes a drag from files of another app, and gives its value only to a listener for the moves of the
/// mouse. So each target tells the shim about it, also one that does not accept files. Else a drop of files
/// would look like a drop of what a person dragged before.
pub(crate) fn accept_drops<S: EventSink>(
    element: &mut impl InteractiveElement,
    id: NodeId,
    frame: &Frame,
    sink: &S,
) {
    if frame.drops.is_empty() {
        return;
    }
    let interactivity = element.interactivity();
    let host = sink.clone();
    interactivity.on_mouse_up(
        MouseButton::Left,
        move |up: &MouseUpEvent, window: &mut Window, cx: &mut App| {
            host.dropped(id, up, window, cx);
        },
    );
    let host = sink.clone();
    interactivity.on_drag_move(
        move |moved: &DragMoveEvent<ExternalPaths>, window: &mut Window, cx: &mut App| {
            let files = moved.drag(cx).paths().iter();
            let files = files.map(|path| path.to_string_lossy().into_owned());
            host.files_dragged(files.collect(), window, cx);
        },
    );
}

/// The style of a target while something that it accepts is over it.
pub(crate) fn drag_over_style<S: EventSink>(
    sink: &S,
    id: NodeId,
    frame: &Frame,
) -> impl Fn(StyleRefinement, &Dragged, &mut Window, &mut App) -> StyleRefinement + 'static {
    let (sink, styles) = (sink.clone(), frame.styles.drag_over.clone());
    move |style, dragged, _window, _cx| {
        if sink.accepts(id, dragged) {
            refined(style, &styles)
        } else {
            style
        }
    }
}

/// The same for files from another app.
pub(crate) fn files_over_style(
    frame: &Frame,
) -> impl Fn(StyleRefinement, &ExternalPaths, &mut Window, &mut App) -> StyleRefinement + 'static {
    let styles = frame.styles.drag_over.clone();
    move |style, _files, _window, _cx| refined(style, &styles)
}

/// Lets a person drag the element. GPUI keeps the place of the press in the state of the element.
pub(crate) fn drag<S: EventSink, E: StatefulInteractiveElement>(
    element: E,
    id: NodeId,
    frame: &Frame,
    sink: &S,
) -> E {
    let Some(kind) = frame.drag.clone() else {
        return element;
    };
    let sink = sink.clone();
    element.on_drag(
        Dragged { source: id, kind },
        move |dragged, _place, window, cx| {
            let size = sink.drag_started(dragged, window, cx);
            let (sink, id) = (sink.clone(), dragged.source);
            cx.new(|_cx| DraggedCopy { sink, id, size })
        },
    )
}

/// The view at the mouse: the element as it was at the start of the drag, with the current content.
struct DraggedCopy<S> {
    sink: S,
    id: NodeId,
    size: Size<Pixels>,
}

impl<S: EventSink> Render for DraggedCopy<S> {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // The node can be gone during the drag.
        (self.sink)
            .dragged_copy(self.id, self.size, window, cx)
            .unwrap_or_else(|| gpui::div().into_any_element())
    }
}
