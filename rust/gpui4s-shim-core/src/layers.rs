//! Popups, menus and tooltips: elements that show over all other elements of the window.
//!
//! A popup is a child of the element that it belongs to, its anchor. GPUI's `deferred` elements keep
//! their place in the tree, so a popup keeps the state of GPUI, its text style and the way of its keys.
//! GPUI draws them after the other elements, and no container around them cuts them off.
//!
//! Only GPUI knows where the anchor is, and only while it draws. So [`LayerElement`] places the popup in
//! `prepaint`. GPUI's `anchored` moves it to the other side of the anchor when it does not fit.
//!
//! The keys of the layer on top, before the Tab key, the key bindings and the nodes get them:
//!
//! - Escape sends `Dismissed` when a layer listens to it.
//! - In a menu, Up, Down, Home, End, Tab and Shift+Tab go from item to item.
//!
//! A text field keeps each key that it uses, and the Input Method Editor (IME) keeps all keys while it has
//! marked text.

use gpui::{
    Anchor, AnyElement, App, AvailableSpace, Bounds, Context, Element, ElementId, GlobalElementId,
    InspectorElementId, IntoElement, LayoutId, ParentElement, Pixels, Point, Position, Render,
    Style, Window, anchored, point, px,
};

use crate::element::EventSink;
use crate::protocol::{Alignment, NodeId, Placement, Side};

/// The number of popups that can be inside each other. GPUI ends the process for more than 10.
pub(crate) const MAX_LAYERS: usize = 8;

/// A popup that does not fit stays this far away from the edge of the window.
const WINDOW_MARGIN: Pixels = px(4.0);

/// The corner of the anchor, the corner of the popup that goes there, and the space between them.
fn corners(side: Side, alignment: Alignment, gap: Pixels) -> (Anchor, Anchor, Point<Pixels>) {
    let none = px(0.0);
    let (target, own) = match (side, alignment) {
        (Side::Below, Alignment::Start) => (Anchor::BottomLeft, Anchor::TopLeft),
        (Side::Below, Alignment::Center) => (Anchor::BottomCenter, Anchor::TopCenter),
        (Side::Below, Alignment::End) => (Anchor::BottomRight, Anchor::TopRight),
        (Side::Above, Alignment::Start) => (Anchor::TopLeft, Anchor::BottomLeft),
        (Side::Above, Alignment::Center) => (Anchor::TopCenter, Anchor::BottomCenter),
        (Side::Above, Alignment::End) => (Anchor::TopRight, Anchor::BottomRight),
        (Side::Right, Alignment::Start) => (Anchor::TopRight, Anchor::TopLeft),
        (Side::Right, Alignment::Center) => (Anchor::RightCenter, Anchor::LeftCenter),
        (Side::Right, Alignment::End) => (Anchor::BottomRight, Anchor::BottomLeft),
        (Side::Left, Alignment::Start) => (Anchor::TopLeft, Anchor::TopRight),
        (Side::Left, Alignment::Center) => (Anchor::LeftCenter, Anchor::RightCenter),
        (Side::Left, Alignment::End) => (Anchor::BottomLeft, Anchor::BottomRight),
    };
    let offset = match side {
        Side::Below => point(none, gap),
        Side::Above => point(none, -gap),
        Side::Right => point(gap, none),
        Side::Left => point(-gap, none),
    };
    (target, own, offset)
}

/// The place of a popup in the tree. It takes no space in the layout, and draws the popup later.
pub(crate) struct LayerElement<S> {
    pub sink: S,
    pub id: NodeId,
    pub anchor: NodeId,
    pub placement: Placement,
    pub content: Option<AnyElement>,
}

impl<S: EventSink> Element for LayerElement<S> {
    type RequestLayoutState = ();
    type PrepaintState = ();

    fn id(&self) -> Option<ElementId> {
        None
    }

    fn source_location(&self) -> Option<&'static std::panic::Location<'static>> {
        None
    }

    fn request_layout(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        window: &mut Window,
        cx: &mut App,
    ) -> (LayoutId, ()) {
        let style = Style {
            position: Position::Absolute,
            ..Style::default()
        };
        (window.request_layout(style, None, cx), ())
    }

    fn prepaint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        bounds: Bounds<Pixels>,
        _layout: &mut (),
        window: &mut Window,
        cx: &mut App,
    ) {
        let Some(content) = self.content.take() else {
            return;
        };
        let layer = anchored()
            .snap_to_window_with_margin(WINDOW_MARGIN)
            .child(Measured {
                sink: self.sink.clone(),
                id: self.id,
                element: content,
            });
        let layer = match self.placement {
            Placement::Beside {
                side,
                alignment,
                gap,
            } => {
                let anchor = self.anchor;
                let target = (self.sink).with_handles(window, cx, |handles| handles.bounds(anchor));
                let (corner, own, offset) = corners(side, alignment, px(gap.value()));
                layer
                    .anchor(own)
                    .attach(target.flatten().unwrap_or(bounds), corner)
                    .offset(offset)
            }
            Placement::At { position } => {
                layer.position(point(px(position.x.value()), px(position.y.value())))
            }
        };
        let mut layer = layer.into_any_element();
        let space = window.viewport_size().map(AvailableSpace::Definite);
        layer.layout_as_root(space, window, cx);
        window.defer_draw(layer, Point::default(), 0, None);
        self.sink.layer_drawn(self.id, window, cx);
    }

    fn paint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        _bounds: Bounds<Pixels>,
        _layout: &mut (),
        _prepaint: &mut (),
        _window: &mut Window,
        _cx: &mut App,
    ) {
    }
}

/// Tells the shim where an element is. It changes nothing in the layout.
pub(crate) struct Measured<S> {
    pub sink: S,
    pub id: NodeId,
    pub element: AnyElement,
}

impl<S: EventSink> Element for Measured<S> {
    type RequestLayoutState = ();
    type PrepaintState = ();

    fn id(&self) -> Option<ElementId> {
        None
    }

    fn source_location(&self) -> Option<&'static std::panic::Location<'static>> {
        None
    }

    fn request_layout(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        window: &mut Window,
        cx: &mut App,
    ) -> (LayoutId, ()) {
        (self.element.request_layout(window, cx), ())
    }

    fn prepaint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        bounds: Bounds<Pixels>,
        _layout: &mut (),
        window: &mut Window,
        cx: &mut App,
    ) {
        let id = self.id;
        // Before the element, because a popup in it needs the place.
        let _ = (self.sink).with_handles(window, cx, |handles| handles.measured(id, bounds));
        self.element.prepaint(window, cx);
    }

    fn paint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        _bounds: Bounds<Pixels>,
        _layout: &mut (),
        _prepaint: &mut (),
        window: &mut Window,
        cx: &mut App,
    ) {
        self.element.paint(window, cx);
    }
}

/// The content of a tooltip. GPUI wants a view for it, and draws it at the mouse.
pub(crate) struct TooltipView<S> {
    pub sink: S,
    pub id: NodeId,
    pub level: usize,
}

impl<S: EventSink> Render for TooltipView<S> {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // The tooltip can be gone before GPUI hides it.
        (self.sink)
            .tooltip_content(self.id, self.level, window, cx)
            .unwrap_or_else(|| gpui::div().into_any_element())
    }
}
