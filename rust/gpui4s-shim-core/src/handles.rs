//! What a window keeps for its nodes between the frames: the focus handles and the scroll handles.
//!
//! GPUI can keep both in the state of an element, but then no code outside the element reaches them.
//! The shim needs them for the Tab key, for the command `FocusNode`, and to scroll a node that gets
//! the focus into view.

use std::collections::HashMap;

use gpui::{App, Bounds, FocusHandle, Pixels, ScrollHandle, Subscription, Window, px};

use crate::motion::Motions;
use crate::protocol::{EventKind, Focusability, NodeId};
use crate::tree::{Node, RetainedTree, ScrollAxes};

struct FocusEntry {
    handle: FocusHandle,
    focusability: Focusability,
    /// They tell Scala about the focus. It is empty when the node never listened.
    subscriptions: Vec<Subscription>,
}

/// A container around a node that must come into view.
#[derive(Clone)]
pub(crate) struct Scroller {
    handle: ScrollHandle,
    axes: ScrollAxes,
}

#[derive(Default)]
pub(crate) struct Handles {
    focus: HashMap<NodeId, FocusEntry>,
    scroll: HashMap<NodeId, ScrollHandle>,
    /// The node that the next frame scrolls into view.
    reveal: Option<NodeId>,
    /// The node that this frame scrolls into view, with the containers around it that scroll. A row of a
    /// virtual list takes it later than the other nodes.
    revealed_now: Option<(NodeId, Vec<Scroller>)>,
    /// Where some nodes are in the last frame. Only the nodes that need it are here.
    bounds: HashMap<NodeId, Bounds<Pixels>>,
    /// The popups and menus of the last frame. The one on top is the last one.
    layers: Vec<NodeId>,
    pub motions: Motions,
}

impl Handles {
    /// The focus handle of a node. The next call for the node gives the same one, so the node keeps
    /// its focus.
    pub fn focus(&mut self, id: NodeId, focusability: Focusability, cx: &App) -> FocusHandle {
        let entry = self.focus.entry(id).or_insert_with(|| FocusEntry {
            handle: cx.focus_handle(),
            focusability: Focusability::Focusable,
            subscriptions: Vec::new(),
        });
        if entry.focusability != focusability {
            let (index, is_tab_stop) = match focusability {
                Focusability::NotFocusable | Focusability::Focusable => (0, false),
                Focusability::TabStop { index } => (index, true),
            };
            entry.focusability = focusability;
            entry.handle = entry
                .handle
                .clone()
                .tab_index(index as isize)
                .tab_stop(is_tab_stop);
        }
        entry.handle.clone()
    }

    /// The scroll handle of a node. The next call for the node gives the same one, so the node keeps
    /// its scroll offset.
    pub fn scroll(&mut self, id: NodeId) -> ScrollHandle {
        self.scroll.entry(id).or_default().clone()
    }

    /// The node that has the focus of the window.
    pub fn focused(&self, window: &Window) -> Option<NodeId> {
        self.focus
            .iter()
            .find(|(_, entry)| entry.handle.is_focused(window))
            .map(|(id, _)| *id)
    }

    pub fn reveal(&mut self, id: NodeId) {
        self.reveal = Some(id);
    }

    /// Call it at the start of a frame. A request is for one frame.
    pub fn start_frame(&mut self, tree: &RetainedTree) {
        self.revealed_now = self.reveal.take().map(|id| (id, self.scrollers(tree, id)));
        self.bounds.clear();
        self.layers.clear();
    }

    pub fn measured(&mut self, id: NodeId, bounds: Bounds<Pixels>) {
        self.bounds.insert(id, bounds);
    }

    /// Where the last frame shows a node. `None` means that nothing measured it.
    pub fn bounds(&self, id: NodeId) -> Option<Bounds<Pixels>> {
        self.bounds.get(&id).copied()
    }

    pub fn layer_drawn(&mut self, id: NodeId) {
        self.layers.push(id);
    }

    pub fn layers(&self) -> &[NodeId] {
        &self.layers
    }

    /// The containers around the node that scroll, the inner one first, when the node must come into
    /// view in this frame. It gives them one time.
    pub fn take_reveal(&mut self, id: NodeId) -> Option<Vec<Scroller>> {
        let (_, scrollers) = self.revealed_now.take_if(|(node, _)| *node == id)?;
        Some(scrollers)
    }

    fn scrollers(&mut self, tree: &RetainedTree, id: NodeId) -> Vec<Scroller> {
        tree.ancestors(id)
            .filter_map(|ancestor| {
                let frame = tree.node(ancestor).and_then(Node::frame)?;
                frame.scrolls().then(|| Scroller {
                    handle: self.scroll(ancestor),
                    axes: frame.scroll_axes(),
                })
            })
            .collect()
    }

    /// Forgets the nodes that are gone. When GPUI has the last handle of the node with the focus, it
    /// takes the focus away.
    pub fn retain(&mut self, tree: &RetainedTree) {
        self.focus.retain(|id, _| tree.is_focusable(*id));
        self.scroll.retain(|id, _| tree.node(*id).is_some());
        self.motions.retain(tree);
    }

    /// Calls `subscribe` for each node that listens to its focus and has no subscriptions yet.
    pub fn subscribe(
        &mut self,
        tree: &RetainedTree,
        mut subscribe: impl FnMut(NodeId, &FocusHandle) -> Vec<Subscription>,
    ) {
        for (id, entry) in &mut self.focus {
            let listens = [EventKind::Focus, EventKind::Blur]
                .into_iter()
                .any(|kind| tree.listens(*id, kind));
            // A node that stops to listen keeps them, and the shim then drops its events.
            if listens && entry.subscriptions.is_empty() {
                entry.subscriptions = subscribe(*id, &entry.handle);
            }
        }
    }
}

/// Scrolls the containers until `bounds` is in view, with the shortest way. `true` means that an
/// offset changed, so the window must draw again.
pub(crate) fn scroll_into_view(mut bounds: Bounds<Pixels>, scrollers: &[Scroller]) -> bool {
    let mut has_changed = false;
    for Scroller { handle, axes } in scrollers {
        let view = handle.bounds();
        let mut offset = handle.offset();
        if axes.x {
            let distance = distance(bounds.left(), bounds.right(), view.left(), view.right());
            offset.x += distance;
            bounds.origin.x += distance;
        }
        if axes.y {
            let distance = distance(bounds.top(), bounds.bottom(), view.top(), view.bottom());
            offset.y += distance;
            bounds.origin.y += distance;
        }
        if offset != handle.offset() {
            handle.set_offset(offset);
            has_changed = true;
        }
    }
    has_changed
}

/// How far the content must move, so that the part from `start` to `end` is in the view. A part that
/// is larger than the view shows its start, except when it fills the view already.
fn distance(start: Pixels, end: Pixels, view_start: Pixels, view_end: Pixels) -> Pixels {
    let fits = end - start <= view_end - view_start;
    let fills = start <= view_start && end >= view_end;
    if fills {
        px(0.0)
    } else if start < view_start || !fits {
        view_start - start
    } else if end > view_end {
        view_end - end
    } else {
        px(0.0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_content_moves_the_shortest_way_into_the_view() {
        let moved =
            |start: f32, end: f32| f32::from(distance(px(start), px(end), px(10.0), px(50.0)));
        for (start, end, expected) in [
            (10.0, 50.0, 0.0),
            (20.0, 30.0, 0.0),
            (0.0, 20.0, 10.0),
            (45.0, 60.0, -10.0),
            // Larger than the view.
            (20.0, 100.0, -10.0),
            (-50.0, 20.0, 60.0),
            (0.0, 100.0, 0.0),
        ] {
            assert_eq!(moved(start, end), expected, "{start} to {end}");
        }
    }
}
