//! Builds GPUI elements from the retained tree.

use gpui::{
    AnyElement, App, AppContext, Bounds, ClickEvent, Element, ElementId, GlobalElementId,
    ImageCacheError, InspectorElementId, InteractiveElement, IntoElement, KeyDownEvent, KeyUpEvent,
    LayoutId, MouseDownEvent, MouseMoveEvent, MouseUpEvent, ParentElement, Point, ScrollEvent,
    SharedString, Size, StatefulInteractiveElement, StyleRefinement, Styled, StyledImage, Window,
    canvas, div, img,
};

use crate::drag::{self, COPY_OPACITY, Dragged};
use crate::drawing::{Drawing, drawing_element};
use crate::handles::{Handles, Scroller, scroll_into_view};
use crate::images::{ImageLoader, ImageRequest, paint_svg};
use crate::layers::{LayerElement, MAX_LAYERS, Measured, TooltipView};
use crate::list::{RowsElement, is_drawn};
use crate::protocol::{
    AbsoluteLength, AlignContent, AlignItems, ClickCount, ClickSource, Color, CursorStyle,
    DefiniteLength, Display, Event, EventKind, FlexDirection, FlexWrap, HoverEvent, ImageColors,
    ImageId, ImageSource, KeyPress, Keystroke, Layer, Length, Lines, Listeners, Modifiers,
    MouseButton, NodeId, ObjectFit, Overflow, Pixels, Placement, Position, ScrollDelta,
    StyleProperty, StylePropertyName,
};
use crate::text_field::{self, FieldHost, FieldLine};
use crate::tree::{
    CanvasNode, DivNode, Frame, ImgNode, ListNode, Node, RetainedTree, StyleTable, SvgNode,
    TextFieldNode,
};
use std::ops::Range;
use std::rc::Rc;

/// The number of levels that the shim draws. The root of a window is level 1.
///
/// GPUI lays out and paints with recursion, and a stack overflow ends the process. The main thread
/// has a stack of 8 MB. On such a stack, 500 levels work and 700 overflow in a debug build. In a
/// release build, 1000 work and 1500 overflow (measured with GPUI 0.3.0 on macOS arm64).
pub const MAX_DRAWN_LEVELS: usize = 256;

/// What one call of [`build`] did.
#[derive(Debug, Default)]
pub(crate) struct Drawn {
    /// A node was below [`MAX_DRAWN_LEVELS`], so it does not show.
    pub too_deep: bool,
    /// A popup was inside more than [`MAX_LAYERS`] other ones, so it does not show.
    pub too_many_layers: bool,
    /// The texts, from the root down and from the first child to the last.
    #[cfg(any(test, feature = "drawn-texts"))]
    pub texts: Vec<String>,
}

/// Gets the events of the nodes. GPUI keeps the copies of it until the next frame.
pub(crate) trait EventSink: FieldHost {
    fn emit(&self, event: Event, window: &Window, cx: &mut App);

    /// GPUI drew the image, or it cannot do so. It comes for each frame.
    fn image_drawn(&self, id: ImageId, result: Result<(), &str>, cx: &mut App);

    /// The elements of the rows of a virtual list that GPUI must draw, with their indexes. It asks Scala
    /// for the rows that are missing. GPUI calls it during the draw.
    fn rows(
        &self,
        list: NodeId,
        visible: &Range<usize>,
        level: usize,
        window: &mut Window,
        cx: &mut App,
    ) -> Vec<(usize, AnyElement)>;

    /// What a canvas shows. It asks Scala when the size is not the one of the last request. GPUI calls it
    /// during the draw. `None` never asks.
    fn drawing(&self, id: NodeId, size: Option<Size<gpui::Pixels>>, cx: &mut App) -> Drawing;

    /// Runs a function with what the window keeps for its nodes. `None` means that the window is gone.
    fn with_handles<A>(
        &self,
        window: &mut Window,
        cx: &mut App,
        body: impl FnOnce(&mut Handles) -> A,
    ) -> Option<A>;

    /// GPUI draws a popup or a menu in this frame.
    fn layer_drawn(&self, id: NodeId, window: &mut Window, cx: &mut App);

    /// A mouse button went down outside a popup that listens to it.
    fn pressed_outside(
        &self,
        id: NodeId,
        place: Point<gpui::Pixels>,
        window: &mut Window,
        cx: &mut App,
    );

    /// The content of a tooltip that shows now. `None` means that the node is gone.
    fn tooltip_content(
        &self,
        id: NodeId,
        level: usize,
        window: &mut Window,
        cx: &mut App,
    ) -> Option<AnyElement>;

    /// A person starts to drag an element. It gives the size of the element in the last frame.
    fn drag_started(
        &self,
        dragged: &Dragged,
        window: &mut Window,
        cx: &mut App,
    ) -> Size<gpui::Pixels>;

    /// If a person can drop this on the node.
    fn accepts(&self, target: NodeId, dragged: &Dragged) -> bool;

    /// A person moves files from another app over the window.
    fn files_dragged(&self, files: Rc<[String]>, window: &mut Window, cx: &mut App);

    /// The left mouse button went up over a node that accepts drops.
    fn dropped(&self, target: NodeId, up: &MouseUpEvent, window: &mut Window, cx: &mut App);

    /// The copy of a dragged element that shows at the mouse. `None` means that the node is gone.
    fn dragged_copy(
        &self,
        id: NodeId,
        size: Size<gpui::Pixels>,
        window: &mut Window,
        cx: &mut App,
    ) -> Option<AnyElement>;
}

/// A transparent layer over all elements of a window. The mouse does not reach what is below it.
pub(crate) struct InputLayer {
    window: Size<gpui::Pixels>,
}

impl InputLayer {
    pub fn new(window: Size<gpui::Pixels>) -> Self {
        Self { window }
    }

    /// An absolute element takes no part in the layout of the other children of the root.
    fn into_element(self) -> AnyElement {
        div()
            .absolute()
            .top_0()
            .left_0()
            .w(self.window.width)
            .h(self.window.height)
            .occlude()
            .into_any_element()
    }
}

/// Builds the elements of a window. The layer goes over them. Scala makes sure that the root is a
/// `Div`, and a root that is a text has no listener below the layer.
pub(crate) fn build_root(
    tree: &RetainedTree,
    root: NodeId,
    layer: Option<InputLayer>,
    sink: &impl EventSink,
    handles: &mut Handles,
    cx: &App,
) -> (Option<AnyElement>, Drawn) {
    handles.start_frame(tree);
    let mut builder = Builder {
        tree,
        sink,
        handles,
        cx,
        is_covered: layer.is_some(),
        purpose: Purpose::Window,
        drawn: Drawn::default(),
    };
    let built = builder.build(root, 1, layer);
    (built.map(|built| built.element), builder.drawn)
}

/// The part of a virtual list that a frame draws.
pub(crate) struct ListView<'a> {
    pub list: NodeId,
    pub visible: &'a Range<usize>,
    /// The rows with these nodes are drawn also outside the view.
    pub busy: &'a [NodeId],
    /// The level of the rows in the tree.
    pub level: usize,
    /// GPUI draws a question over the window.
    pub is_covered: bool,
}

/// Builds the content of a tooltip.
pub(crate) fn build_tooltip(
    tree: &RetainedTree,
    id: NodeId,
    level: usize,
    sink: &impl EventSink,
    handles: &mut Handles,
    cx: &App,
) -> (Option<AnyElement>, Drawn) {
    let mut builder = Builder {
        tree,
        sink,
        handles,
        cx,
        is_covered: false,
        purpose: Purpose::Window,
        drawn: Drawn::default(),
    };
    let built = builder.build(id, level, None);
    (built.map(|built| built.element), builder.drawn)
}

/// Builds the copy of a dragged element. It has no listener, no focus and no state, and the mouse goes
/// through it. A virtual list in it shows no rows.
pub(crate) fn build_dragged_copy(
    tree: &RetainedTree,
    id: NodeId,
    size: Size<gpui::Pixels>,
    sink: &impl EventSink,
    handles: &mut Handles,
    cx: &App,
) -> (Option<AnyElement>, Drawn) {
    let mut builder = Builder {
        tree,
        sink,
        handles,
        cx,
        is_covered: false,
        purpose: Purpose::Copy { root: id, size },
        drawn: Drawn::default(),
    };
    let built = builder.build(id, 1, None);
    let element = built.map(|built| {
        let mut around = div().opacity(COPY_OPACITY).child(built.element);
        // GPUI draws the copy outside of the elements that give the text its style.
        for name in [StylePropertyName::TextColor, StylePropertyName::TextSize] {
            let inherited = (tree.ancestors(id))
                .filter_map(|around| tree.node(around)?.frame())
                .find_map(|frame| frame.styles.base.get(&name.code()));
            if let Some(property) = inherited {
                apply_style(around.style(), *property);
            }
        }
        around.into_any_element()
    });
    (element, builder.drawn)
}

/// Builds the rows of a virtual list that the tree has now: the ones near the view, and the busy ones.
/// A row outside the view gives no text to [`Drawn::texts`].
pub(crate) fn build_rows(
    tree: &RetainedTree,
    view: &ListView,
    sink: &impl EventSink,
    handles: &mut Handles,
    cx: &App,
) -> (Vec<(usize, AnyElement)>, Drawn) {
    let mut builder = Builder {
        tree,
        sink,
        handles,
        cx,
        is_covered: view.is_covered,
        purpose: Purpose::Window,
        drawn: Drawn::default(),
    };
    let &ListView {
        list,
        visible,
        level,
        ..
    } = view;
    let Some(Node::VirtualList(node)) = tree.node(list) else {
        return (Vec::new(), builder.drawn);
    };
    let count = node.rows.count.value() as usize;
    let busy: Vec<NodeId> = (view.busy.iter())
        .filter_map(|&id| tree.child_with(list, id))
        .collect();
    let mut rows = Vec::new();
    for (index, &child) in node.rows.indexes.iter().zip(&node.children) {
        let index = index.value() as usize;
        if is_drawn(index, visible, count) || busy.contains(&child) {
            #[cfg(any(test, feature = "drawn-texts"))]
            let texts = builder.drawn.texts.len();
            if let Some(row) = builder.build(child, level, None) {
                rows.push((index, row.element));
            }
            #[cfg(any(test, feature = "drawn-texts"))]
            if !visible.contains(&index) {
                builder.drawn.texts.truncate(texts);
            }
        }
    }
    (rows, builder.drawn)
}

/// What the elements are for.
#[derive(Clone, Copy, PartialEq)]
enum Purpose {
    Window,
    /// The copy of the dragged element `root`, with the size that the element has.
    Copy {
        root: NodeId,
        size: Size<gpui::Pixels>,
    },
}

/// What each call of [`Builder::build`] for one frame needs.
struct Builder<'a, S> {
    tree: &'a RetainedTree,
    sink: &'a S,
    handles: &'a mut Handles,
    cx: &'a App,
    /// GPUI draws a question over the window, so no popup gets the mouse.
    is_covered: bool,
    purpose: Purpose,
    drawn: Drawn,
}

/// What only a `Div` has.
#[derive(Default)]
struct Extras {
    /// The node of the tooltip with its level.
    tooltip: Option<(NodeId, usize)>,
    /// A popup in the element needs to know where the element is.
    is_measured: bool,
}

struct Built {
    element: AnyElement,
    /// GPUI keeps state for this element or for one below it. `Frame::has_state` has the kinds of
    /// state. Each new kind must set it too.
    has_state: bool,
}

impl<S: EventSink> Builder<'_, S> {
    /// Builds the element of a node and of everything below it.
    ///
    /// GPUI stores the state of an element under its ID and the IDs of all elements around it. So
    /// each element with state below it has an ID, also without a listener. Then a listener that
    /// comes or goes changes no ID around a state. An element with no state in it needs no ID, and an
    /// ID costs time in each frame.
    ///
    /// It is recursive, and [`MAX_DRAWN_LEVELS`] limits its depth.
    fn build(&mut self, id: NodeId, level: usize, layer: Option<InputLayer>) -> Option<Built> {
        if level > MAX_DRAWN_LEVELS {
            self.drawn.too_deep = true;
            return None;
        }
        let tree = self.tree;
        match tree.node(id)? {
            Node::Text(text) => {
                #[cfg(any(test, feature = "drawn-texts"))]
                self.drawn.texts.push(text.clone());
                // A text has no style. GPUI gives it the text style of the elements around it.
                Some(Built {
                    element: SharedString::from(text.clone()).into_any_element(),
                    has_state: false,
                })
            }
            Node::Img(node) => Some(self.img(id, node)),
            Node::Svg(node) => Some(self.svg(id, node)),
            Node::TextField(node) => Some(self.text_field(id, node)),
            Node::VirtualList(node) => Some(self.virtual_list(id, node, level)),
            Node::Canvas(node) => Some(self.canvas(id, node)),
            Node::Div(node) => Some(self.div(id, node, level, layer, false)),
        }
    }

    fn is_copy(&self) -> bool {
        self.purpose != Purpose::Window
    }

    /// Sets the base style of a node for this frame.
    fn refine_base(&mut self, style: &mut StyleRefinement, id: NodeId, frame: &Frame) {
        refine(style, &self.handles.motions.style(id, frame));
        if let Purpose::Copy { root, size } = self.purpose
            && root == id
        {
            // The copy is not in the layout of the parent, which can give an element its size.
            let size = size.map(|length| Some(gpui::Length::from(length)));
            style.size = gpui::SizeRefinement {
                width: size.width,
                height: size.height,
            };
            style.min_size = style.size.clone();
            style.max_size = style.size.clone();
            style.margin = gpui::EdgesRefinement::default();
        }
    }

    /// `is_layer` means that the element shows over the other elements, so the mouse must not reach what is
    /// below it.
    fn div(
        &mut self,
        id: NodeId,
        node: &DivNode,
        level: usize,
        layer: Option<InputLayer>,
        is_layer: bool,
    ) -> Built {
        let frame = &node.frame;
        let mut element = div();
        self.refine_base(element.style(), id, frame);
        let mut has_state = frame.has_state;
        let mut has_popup = false;
        let mut tooltip = None;
        for &child in &node.children {
            let layer = self.tree.layer(child);
            let built = match layer.placement() {
                Some(_) if self.is_copy() => None,
                Some(placement) => {
                    has_popup = true;
                    self.popup(child, id, placement, level + 1)
                }
                None if layer == Layer::Tooltip => {
                    tooltip = tooltip.or(Some((child, level + 1)));
                    None
                }
                None => self.build(child, level + 1, None),
            };
            if let Some(built) = built {
                has_state |= built.has_state;
                element = element.child(built.element);
            }
        }
        element = element
            .children(self.reveal_element(id, frame))
            .children(layer.map(InputLayer::into_element));
        if is_layer {
            element = element.occlude();
            if self.is_covered {
                let cover = div().absolute().top_0().left_0().size_full().occlude();
                element = element.child(cover);
            }
            if frame.listeners.contains(EventKind::Dismiss) {
                let sink = self.sink.clone();
                element = element.on_mouse_down_out(move |down, window, cx| {
                    sink.pressed_outside(id, down.position, window, cx);
                });
            }
        }
        let extras = Extras {
            tooltip,
            is_measured: has_popup,
        };
        self.finish_with(element, id, frame, has_state, extras)
    }

    /// A popup or a menu, as a child of the element that it belongs to.
    fn popup(
        &mut self,
        id: NodeId,
        anchor: NodeId,
        placement: Placement,
        level: usize,
    ) -> Option<Built> {
        let Some(Node::Div(node)) = self.tree.node(id) else {
            return None;
        };
        if level > MAX_DRAWN_LEVELS {
            self.drawn.too_deep = true;
            return None;
        }
        let around = (self.tree.ancestors(id))
            .filter(|&around| self.tree.layer(around).placement().is_some())
            .count();
        if around >= MAX_LAYERS {
            self.drawn.too_many_layers = true;
            return None;
        }
        let Built { element, has_state } = self.div(id, node, level, None, true);
        let element = LayerElement {
            sink: self.sink.clone(),
            id,
            anchor,
            placement,
            content: Some(element),
        };
        Some(Built {
            element: element.into_any_element(),
            has_state,
        })
    }

    /// Adds the listeners, and what needs state in GPUI.
    fn finish<E>(&mut self, element: E, id: NodeId, frame: &Frame, has_state: bool) -> Built
    where
        E: InteractiveElement + Styled + Element,
    {
        self.finish_with(element, id, frame, has_state, Extras::default())
    }

    fn finish_with<E>(
        &mut self,
        mut element: E,
        id: NodeId,
        frame: &Frame,
        has_state: bool,
        extras: Extras,
    ) -> Built
    where
        E: InteractiveElement + Styled + Element,
    {
        if self.is_copy() {
            return Built {
                element: element.into_any_element(),
                has_state: false,
            };
        }
        listen(&mut element, id, frame.listeners, self.sink);
        drag::accept_drops(&mut element, id, frame, self.sink);
        if !frame.drops.is_empty() && !frame.styles.drag_over.is_empty() {
            element = element.drag_over(drag::drag_over_style(self.sink, id, frame));
            if frame.drops.iter().any(|kind| **kind == *drag::FILES) {
                element = element.drag_over(drag::files_over_style(frame));
            }
        }
        // Only a build with `test-support` keeps the selector.
        let element = element.debug_selector(|| debug_selector(id));
        let element = if has_state {
            let mut element = self.with_state(element.id(element_id(id)), id, frame);
            if let Some((id, level)) = extras.tooltip.filter(|_| !self.is_covered) {
                let sink = self.sink.clone();
                element = element.tooltip(move |_window, cx| {
                    let sink = sink.clone();
                    cx.new(|_cx| TooltipView { sink, id, level }).into()
                });
            }
            element.into_any_element()
        } else {
            element.into_any_element()
        };
        let element = if extras.is_measured || frame.drag.is_some() || !frame.drops.is_empty() {
            let sink = self.sink.clone();
            Measured { sink, id, element }.into_any_element()
        } else {
            element
        };
        Built { element, has_state }
    }

    /// The image with this ID. It is `None` when Scala gave the node no image, or removed it.
    fn request(&self, image: Option<ImageId>) -> Option<ImageRequest> {
        let id = image?;
        let source = self.tree.image(id)?.clone();
        Some(ImageRequest { id, source })
    }

    /// While GPUI loads the image, and when it cannot show it, the element is empty. GPUI draws the
    /// window again after the load.
    fn img(&mut self, id: NodeId, node: &ImgNode) -> Built {
        let request = self.request(node.image);
        let sink = self.sink.clone();
        let mut element = img(move |window: &mut Window, cx: &mut App| {
            let request = request.as_ref()?;
            let loaded = window.use_asset::<ImageLoader>(request, cx)?;
            let result = loaded.as_ref().map(|_| ()).map_err(SharedString::as_ref);
            sink.image_drawn(request.id, result, cx);
            Some(loaded.map_err(ImageCacheError::Asset))
        })
        .object_fit(match node.style.object_fit {
            ObjectFit::Fill => gpui::ObjectFit::Fill,
            ObjectFit::Contain => gpui::ObjectFit::Contain,
            ObjectFit::Cover => gpui::ObjectFit::Cover,
            ObjectFit::ScaleDown => gpui::ObjectFit::ScaleDown,
            ObjectFit::None => gpui::ObjectFit::None,
        })
        .grayscale(match node.style.colors {
            ImageColors::Original => false,
            ImageColors::Grayscale => true,
        });
        self.refine_base(element.style(), id, &node.frame);
        let mut built = self.finish(element, id, &node.frame, node.frame.has_state);
        // An image has no children, so the invisible element goes around it.
        if let Some(scrollers) = self.take_reveal(id) {
            let element = built.element;
            built.element = Revealed { element, scrollers }.into_any_element();
        }
        built
    }

    /// The shape fills the element. An element with no size shows nothing, as in GPUI.
    fn svg(&mut self, id: NodeId, node: &SvgNode) -> Built {
        let shape = self.request(node.image).and_then(|request| {
            let ImageSource::Bytes { bytes, .. } = request.source else {
                return None;
            };
            let sink = self.sink.clone();
            let paint =
                move |bounds: Bounds<gpui::Pixels>, _: (), window: &mut Window, cx: &mut App| {
                    // GPUI gives an error for an empty element, and that is no problem of the image.
                    if !bounds.is_empty() {
                        let result = paint_svg(request.id, &bytes, bounds, window, cx);
                        sink.image_drawn(
                            request.id,
                            result.as_ref().map(|_| ()).map_err(String::as_str),
                            cx,
                        );
                    }
                };
            Some(
                canvas(|_, _, _| (), paint)
                    .absolute()
                    .top_0()
                    .left_0()
                    .size_full(),
            )
        });
        let mut element = div();
        self.refine_base(element.style(), id, &node.frame);
        let element = element
            .children(shape)
            .children(self.reveal_element(id, &node.frame));
        self.finish(element, id, &node.frame, node.frame.has_state)
    }

    /// A canvas has no size of its own, so the app must give one.
    fn canvas(&mut self, id: NodeId, node: &CanvasNode) -> Built {
        let mut element = div();
        self.refine_base(element.style(), id, &node.frame);
        let element = element
            .child(drawing_element(self.sink.clone(), id, self.is_copy()))
            .children(self.reveal_element(id, &node.frame));
        self.finish(element, id, &node.frame, node.frame.has_state)
    }

    /// GPUI gives no width to a field in a row by itself, so the app must give one.
    fn text_field(&mut self, id: NodeId, node: &TextFieldNode) -> Built {
        let frame = &node.frame;
        if self.is_copy() {
            let text = (self.sink).with_field(id, |field| text_field::drawn_text(field.editor()));
            let text = text.filter(|text| !text.is_empty());
            let text = text.unwrap_or_else(|| node.placeholder.clone());
            #[cfg(any(test, feature = "drawn-texts"))]
            self.drawn.texts.push(text.clone());
            let mut element = div();
            self.refine_base(element.style(), id, frame);
            let element = element.child(text);
            return self.finish(element, id, frame, false);
        }
        let focus = frame
            .is_focusable()
            .then(|| self.handles.focus(id, frame.focusability, self.cx));
        let _drawn = self.sink.with_field(id, |field| {
            field.focus = focus;
            text_field::drawn_text(field.editor())
        });
        #[cfg(any(test, feature = "drawn-texts"))]
        self.drawn.texts.push(
            _drawn
                .filter(|text| !text.is_empty())
                .unwrap_or_else(|| node.placeholder.clone()),
        );
        let mut element = div().cursor_text();
        self.refine_base(element.style(), id, frame);
        let sink = self.sink.clone();
        let keys = self.sink.clone();
        let element = element
            .on_mouse_down(gpui::MouseButton::Left, move |down, window, cx| {
                text_field::press_mouse(&sink, id, down, window, cx);
            })
            .on_key_down(move |down, window, cx| {
                if text_field::press_key(&keys, id, &down.keystroke, window, cx) {
                    cx.stop_propagation();
                }
            })
            .child(FieldLine {
                host: self.sink.clone(),
                id,
                placeholder: node.placeholder.clone().into(),
            })
            .children(self.reveal_element(id, frame));
        self.finish(element, id, frame, frame.has_state)
    }

    /// The rows come during the draw, because only GPUI knows the view.
    fn virtual_list(&mut self, id: NodeId, node: &ListNode, level: usize) -> Built {
        let mut element = div();
        self.refine_base(element.style(), id, &node.frame);
        element.style().overflow.y = Some(gpui::Overflow::Scroll);
        if self.is_copy() {
            return self.finish(element, id, &node.frame, false);
        }
        let element = element
            .child(RowsElement {
                sink: self.sink.clone(),
                list: id,
                count: node.rows.count,
                height: node.rows.height,
                level: level + 1,
            })
            .children(self.reveal_element(id, &node.frame));
        self.finish(element, id, &node.frame, node.frame.has_state)
    }

    fn take_reveal(&mut self, id: NodeId) -> Option<Vec<Scroller>> {
        if self.is_copy() {
            None
        } else {
            self.handles.take_reveal(id)
        }
    }

    /// An invisible child with the size of the node. GPUI tells it where it is, and it then scrolls
    /// the node into view. The next frame shows the result.
    fn reveal_element(&mut self, id: NodeId, frame: &Frame) -> Option<AnyElement> {
        let scrollers = self.take_reveal(id)?;
        let border = focused_border(frame);
        let element = canvas(
            move |bounds, window, cx| {
                // The child is inside the border.
                let border = border.map(|width| width.to_pixels(window.rem_size()));
                reveal(bounds.extend(border), &scrollers, window, cx);
            },
            |_, _, _, _| {},
        );
        // An absolute element takes no part in the layout of the other children.
        Some(
            element
                .absolute()
                .top_0()
                .left_0()
                .size_full()
                .into_any_element(),
        )
    }

    /// Adds what needs state in GPUI: clicks, the hover event, the scroll offset, the focus, and the
    /// styles of the states.
    fn with_state<E: StatefulInteractiveElement>(
        &mut self,
        mut element: E,
        id: NodeId,
        node: &Frame,
    ) -> E {
        let styles = &node.styles;
        if node.listeners.contains(EventKind::Click) {
            let sink = self.sink.clone();
            let is_text_field = self.tree.is_text_field(id);
            element = element.on_click(move |click, window, cx| {
                // Enter and Space do not click a text field.
                if !(is_text_field && matches!(click, ClickEvent::Keyboard(_))) {
                    sink.emit(click_event(id, click), window, cx);
                }
            });
        } else if node.tracks_clicks {
            // It only ends a press that started before the listener went away.
            element = element.on_click(|_, _, _| {});
        }
        if node.listeners.contains(EventKind::Hover) {
            let sink = self.sink.clone();
            element = element.on_hover(move |&is_hovered, window, cx| {
                let event = if is_hovered {
                    HoverEvent::Entered
                } else {
                    HoverEvent::Left
                };
                sink.emit(Event::Hover { node: id, event }, window, cx);
            });
        }
        element = drag::drag(element, id, node, self.sink);
        if node.scrolls() {
            element = element.track_scroll(&self.handles.scroll(id));
        }
        // GPUI uses the styles for the focus only for an element that can have the focus.
        if node.is_focusable() {
            element = element.track_focus(&self.handles.focus(id, node.focusability, self.cx));
            if !styles.in_focus.is_empty() {
                element = element.in_focus(|style| refined(style, &styles.in_focus));
            }
            if !styles.focus.is_empty() {
                element = element.focus(|style| refined(style, &styles.focus));
            }
            if !styles.focus_visible.is_empty() {
                element = element.focus_visible(|style| refined(style, &styles.focus_visible));
            }
        }
        // GPUI looks for the mouse over an element only when the element needs the mouse, and an
        // active style alone does not count (`should_insert_hitbox`). So it gets a hover style too,
        // which can be empty.
        if !styles.hover.is_empty() || !styles.active.is_empty() {
            element = element.hover(|style| refined(style, &styles.hover));
        }
        if !styles.active.is_empty() {
            element = element.active(|style| refined(style, &styles.active));
        }
        element
    }
}

fn reveal(bounds: Bounds<gpui::Pixels>, scrollers: &[Scroller], window: &mut Window, cx: &mut App) {
    if scroll_into_view(bounds, scrollers) {
        // GPUI ignores a request for a new frame while it draws.
        window.defer(cx, |window, _cx| window.refresh());
    }
}

/// An invisible element around an image that must come into view. It changes nothing in the layout.
struct Revealed {
    element: AnyElement,
    scrollers: Vec<Scroller>,
}

impl Element for Revealed {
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
        bounds: Bounds<gpui::Pixels>,
        _layout: &mut (),
        window: &mut Window,
        cx: &mut App,
    ) {
        self.element.prepaint(window, cx);
        reveal(bounds, &self.scrollers, window, cx);
    }

    fn paint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        _bounds: Bounds<gpui::Pixels>,
        _layout: &mut (),
        _prepaint: &mut (),
        window: &mut Window,
        cx: &mut App,
    ) {
        self.element.paint(window, cx);
    }
}

/// Adds the listeners that need no state in GPUI.
fn listen(
    element: &mut impl InteractiveElement,
    id: NodeId,
    listeners: Listeners,
    sink: &impl EventSink,
) {
    let interactivity = element.interactivity();
    if listeners.contains(EventKind::MouseDown) {
        let sink = sink.clone();
        interactivity.on_any_mouse_down(move |down, window, cx| {
            sink.emit(mouse_down_event(id, down), window, cx);
        });
    }
    if listeners.contains(EventKind::MouseUp) {
        let sink = sink.clone();
        interactivity.on_any_mouse_up(move |up, window, cx| {
            sink.emit(mouse_up_event(id, up), window, cx);
        });
    }
    if listeners.contains(EventKind::MouseMove) {
        let sink = sink.clone();
        interactivity.on_mouse_move(move |moved, window, cx| {
            sink.emit(mouse_move_event(id, moved), window, cx);
        });
    }
    if listeners.contains(EventKind::Scroll) {
        let sink = sink.clone();
        interactivity.on_scroll(move |scroll, window, cx| {
            sink.emit(scroll_event(id, scroll), window, cx);
        });
    }
    if listeners.contains(EventKind::KeyDown) {
        let sink = sink.clone();
        interactivity.on_key_down(move |down, window, cx| {
            if !sink.field_takes_key(&down.keystroke, window, cx) {
                sink.emit(key_down_event(id, down), window, cx);
            }
        });
    }
    if listeners.contains(EventKind::KeyUp) {
        let sink = sink.clone();
        interactivity.on_key_up(move |up, window, cx| {
            if !sink.field_takes_key(&up.keystroke, window, cx) {
                sink.emit(key_up_event(id, up), window, cx);
            }
        });
    }
}

/// The border of a node while it has the focus.
fn focused_border(node: &Frame) -> gpui::Edges<gpui::AbsoluteLength> {
    let mut style = StyleRefinement::default();
    let styles = &node.styles;
    for properties in [
        &styles.base,
        &styles.in_focus,
        &styles.focus,
        &styles.focus_visible,
    ] {
        refine(&mut style, properties);
    }
    let widths = style.border_widths;
    let width = |value: Option<gpui::AbsoluteLength>| value.unwrap_or_default();
    gpui::Edges {
        top: width(widths.top),
        right: width(widths.right),
        bottom: width(widths.bottom),
        left: width(widths.left),
    }
}

/// GPUI keeps the mouse down of a click by this ID, so it must be the same in the next frame, and
/// each node must have its own.
fn element_id(id: NodeId) -> ElementId {
    ElementId::Integer(id.0)
}

/// The name under which a test finds the bounds of a node.
pub(crate) fn debug_selector(id: NodeId) -> String {
    format!("g4s-node-{}", id.0)
}

/// GPUI gives finite numbers. If it did not, the number would be 0.
pub(crate) fn pixels(value: gpui::Pixels) -> Pixels {
    Pixels::new(f32::from(value))
        .or_else(|| Pixels::new(0.0))
        .expect("0 is a finite number")
}

fn lines(value: f32) -> Lines {
    Lines::new(value)
        .or_else(|| Lines::new(0.0))
        .expect("0 is a finite number")
}

pub(crate) fn position(point: Point<gpui::Pixels>) -> Position {
    Position {
        x: pixels(point.x),
        y: pixels(point.y),
    }
}

pub(crate) fn modifiers(modifiers: gpui::Modifiers) -> Modifiers {
    Modifiers {
        control: modifiers.control,
        alt: modifiers.alt,
        shift: modifiers.shift,
        platform: modifiers.platform,
        function: modifiers.function,
    }
}

fn click_count(count: usize) -> ClickCount {
    let count = u32::try_from(count).map_or(ClickCount::MAX, |count| count.min(ClickCount::MAX));
    ClickCount::new(count).expect("the count is not more than the maximum")
}

fn mouse_button(button: gpui::MouseButton) -> MouseButton {
    match button {
        gpui::MouseButton::Left => MouseButton::Left,
        gpui::MouseButton::Right => MouseButton::Right,
        gpui::MouseButton::Middle => MouseButton::Middle,
        gpui::MouseButton::Navigate(gpui::NavigationDirection::Back) => MouseButton::NavigateBack,
        gpui::MouseButton::Navigate(gpui::NavigationDirection::Forward) => {
            MouseButton::NavigateForward
        }
    }
}

fn click_event(node: NodeId, click: &ClickEvent) -> Event {
    Event::Click {
        node,
        source: match click {
            ClickEvent::Mouse(_) => ClickSource::Mouse,
            ClickEvent::Keyboard(_) => ClickSource::Keyboard,
            ClickEvent::Touch(_) => ClickSource::Touch,
        },
        position: position(click.position()),
        modifiers: modifiers(click.modifiers()),
        count: click_count(click.click_count()),
    }
}

fn mouse_down_event(node: NodeId, down: &MouseDownEvent) -> Event {
    Event::MouseDown {
        node,
        button: mouse_button(down.button),
        position: position(down.position),
        modifiers: modifiers(down.modifiers),
        count: click_count(down.click_count),
    }
}

fn mouse_up_event(node: NodeId, up: &MouseUpEvent) -> Event {
    Event::MouseUp {
        node,
        button: mouse_button(up.button),
        position: position(up.position),
        modifiers: modifiers(up.modifiers),
        count: click_count(up.click_count),
    }
}

fn mouse_move_event(node: NodeId, moved: &MouseMoveEvent) -> Event {
    Event::MouseMove {
        node,
        position: position(moved.position),
        pressed: moved.pressed_button.map(mouse_button),
        modifiers: modifiers(moved.modifiers),
    }
}

fn scroll_event(node: NodeId, scroll: &ScrollEvent) -> Event {
    Event::Scroll {
        node,
        position: position(scroll.position),
        delta: match scroll.delta {
            gpui::ScrollDelta::Pixels(delta) => ScrollDelta::InPixels {
                x: pixels(delta.x),
                y: pixels(delta.y),
            },
            gpui::ScrollDelta::Lines(delta) => ScrollDelta::InLines {
                x: lines(delta.x),
                y: lines(delta.y),
            },
        },
        modifiers: modifiers(scroll.modifiers),
    }
}

fn keystroke(stroke: &gpui::Keystroke) -> Keystroke {
    Keystroke {
        key: stroke.key.clone(),
        key_char: stroke.key_char.clone(),
        modifiers: modifiers(stroke.modifiers),
    }
}

fn key_down_event(node: NodeId, down: &KeyDownEvent) -> Event {
    Event::KeyDown {
        node,
        keystroke: keystroke(&down.keystroke),
        press: if down.is_held {
            KeyPress::Held
        } else {
            KeyPress::New
        },
    }
}

fn key_up_event(node: NodeId, up: &KeyUpEvent) -> Event {
    Event::KeyUp {
        node,
        keystroke: keystroke(&up.keystroke),
    }
}

fn refine(style: &mut StyleRefinement, properties: &StyleTable) {
    for property in properties.values() {
        apply_style(style, *property);
    }
}

pub(crate) fn refined(mut style: StyleRefinement, properties: &StyleTable) -> StyleRefinement {
    refine(&mut style, properties);
    style
}

/// Sets one property. A property that is not set keeps the default value of GPUI.
fn apply_style(style: &mut StyleRefinement, property: StyleProperty) {
    use StyleProperty as P;

    match property {
        P::Display(value) => style.display = Some(display(value)),
        P::FlexDirection(value) => style.flex_direction = Some(flex_direction(value)),
        P::FlexWrap(value) => style.flex_wrap = Some(flex_wrap(value)),
        P::FlexGrow(value) => style.flex_grow = Some(value.value()),
        P::FlexShrink(value) => style.flex_shrink = Some(value.value()),
        P::FlexBasis(value) => style.flex_basis = Some(length(value)),
        P::AlignItems(value) => style.align_items = Some(align_items(value)),
        P::AlignSelf(value) => style.align_self = Some(align_items(value)),
        P::AlignContent(value) => style.align_content = Some(align_content(value)),
        P::JustifyContent(value) => style.justify_content = Some(align_content(value)),
        P::Width(value) => style.size.width = Some(length(value)),
        P::Height(value) => style.size.height = Some(length(value)),
        P::MinWidth(value) => style.min_size.width = Some(length(value)),
        P::MinHeight(value) => style.min_size.height = Some(length(value)),
        P::MaxWidth(value) => style.max_size.width = Some(length(value)),
        P::MaxHeight(value) => style.max_size.height = Some(length(value)),
        P::PaddingTop(value) => style.padding.top = Some(definite(value)),
        P::PaddingRight(value) => style.padding.right = Some(definite(value)),
        P::PaddingBottom(value) => style.padding.bottom = Some(definite(value)),
        P::PaddingLeft(value) => style.padding.left = Some(definite(value)),
        P::MarginTop(value) => style.margin.top = Some(length(value)),
        P::MarginRight(value) => style.margin.right = Some(length(value)),
        P::MarginBottom(value) => style.margin.bottom = Some(length(value)),
        P::MarginLeft(value) => style.margin.left = Some(length(value)),
        P::ColumnGap(value) => style.gap.width = Some(definite(value)),
        P::RowGap(value) => style.gap.height = Some(definite(value)),
        P::BorderTopWidth(value) => style.border_widths.top = Some(absolute(value)),
        P::BorderRightWidth(value) => style.border_widths.right = Some(absolute(value)),
        P::BorderBottomWidth(value) => style.border_widths.bottom = Some(absolute(value)),
        P::BorderLeftWidth(value) => style.border_widths.left = Some(absolute(value)),
        P::TopLeftRadius(value) => style.corner_radii.top_left = Some(absolute(value)),
        P::TopRightRadius(value) => style.corner_radii.top_right = Some(absolute(value)),
        P::BottomRightRadius(value) => style.corner_radii.bottom_right = Some(absolute(value)),
        P::BottomLeftRadius(value) => style.corner_radii.bottom_left = Some(absolute(value)),
        P::Background(value) => style.background = Some(color(value).into()),
        P::BorderColor(value) => style.border_color = Some(color(value).into()),
        P::TextColor(value) => style.text.color = Some(color(value).into()),
        P::TextSize(value) => style.text.font_size = Some(absolute(value)),
        P::Opacity(value) => style.opacity = Some(value.value()),
        P::Cursor(value) => style.mouse_cursor = Some(cursor_style(value)),
        P::OverflowX(value) => style.overflow.x = Some(overflow(value)),
        P::OverflowY(value) => style.overflow.y = Some(overflow(value)),
    }
}

pub(crate) fn absolute(value: AbsoluteLength) -> gpui::AbsoluteLength {
    match value {
        AbsoluteLength::InPixels(pixels) => gpui::px(pixels.value()).into(),
        AbsoluteLength::InRems(rems) => gpui::rems(rems.value()).into(),
    }
}

fn definite(value: DefiniteLength) -> gpui::DefiniteLength {
    match value {
        DefiniteLength::Absolute(value) => gpui::DefiniteLength::Absolute(absolute(value)),
        DefiniteLength::Relative(fraction) => gpui::DefiniteLength::Fraction(fraction.value()),
    }
}

fn length(value: Length) -> gpui::Length {
    match value {
        Length::Definite(value) => gpui::Length::Definite(definite(value)),
        Length::Auto => gpui::Length::Auto,
    }
}

pub(crate) fn color(value: Color) -> gpui::Rgba {
    gpui::rgba(u32::from_be_bytes([
        value.red,
        value.green,
        value.blue,
        value.alpha,
    ]))
}

fn display(value: Display) -> gpui::Display {
    match value {
        Display::Block => gpui::Display::Block,
        Display::Flex => gpui::Display::Flex,
        Display::None => gpui::Display::None,
    }
}

fn flex_direction(value: FlexDirection) -> gpui::FlexDirection {
    match value {
        FlexDirection::Row => gpui::FlexDirection::Row,
        FlexDirection::Column => gpui::FlexDirection::Column,
        FlexDirection::RowReverse => gpui::FlexDirection::RowReverse,
        FlexDirection::ColumnReverse => gpui::FlexDirection::ColumnReverse,
    }
}

fn flex_wrap(value: FlexWrap) -> gpui::FlexWrap {
    match value {
        FlexWrap::NoWrap => gpui::FlexWrap::NoWrap,
        FlexWrap::Wrap => gpui::FlexWrap::Wrap,
        FlexWrap::WrapReverse => gpui::FlexWrap::WrapReverse,
    }
}

fn align_items(value: AlignItems) -> gpui::AlignItems {
    match value {
        AlignItems::Start => gpui::AlignItems::Start,
        AlignItems::End => gpui::AlignItems::End,
        AlignItems::FlexStart => gpui::AlignItems::FlexStart,
        AlignItems::FlexEnd => gpui::AlignItems::FlexEnd,
        AlignItems::Center => gpui::AlignItems::Center,
        AlignItems::Baseline => gpui::AlignItems::Baseline,
        AlignItems::Stretch => gpui::AlignItems::Stretch,
    }
}

fn align_content(value: AlignContent) -> gpui::AlignContent {
    match value {
        AlignContent::Start => gpui::AlignContent::Start,
        AlignContent::End => gpui::AlignContent::End,
        AlignContent::FlexStart => gpui::AlignContent::FlexStart,
        AlignContent::FlexEnd => gpui::AlignContent::FlexEnd,
        AlignContent::Center => gpui::AlignContent::Center,
        AlignContent::Stretch => gpui::AlignContent::Stretch,
        AlignContent::SpaceBetween => gpui::AlignContent::SpaceBetween,
        AlignContent::SpaceEvenly => gpui::AlignContent::SpaceEvenly,
        AlignContent::SpaceAround => gpui::AlignContent::SpaceAround,
    }
}

fn cursor_style(value: CursorStyle) -> gpui::CursorStyle {
    match value {
        CursorStyle::Arrow => gpui::CursorStyle::Arrow,
        CursorStyle::IBeam => gpui::CursorStyle::IBeam,
        CursorStyle::Crosshair => gpui::CursorStyle::Crosshair,
        CursorStyle::ClosedHand => gpui::CursorStyle::ClosedHand,
        CursorStyle::OpenHand => gpui::CursorStyle::OpenHand,
        CursorStyle::PointingHand => gpui::CursorStyle::PointingHand,
        CursorStyle::ResizeLeft => gpui::CursorStyle::ResizeLeft,
        CursorStyle::ResizeRight => gpui::CursorStyle::ResizeRight,
        CursorStyle::ResizeLeftRight => gpui::CursorStyle::ResizeLeftRight,
        CursorStyle::ResizeUp => gpui::CursorStyle::ResizeUp,
        CursorStyle::ResizeDown => gpui::CursorStyle::ResizeDown,
        CursorStyle::ResizeUpDown => gpui::CursorStyle::ResizeUpDown,
        CursorStyle::ResizeUpLeftDownRight => gpui::CursorStyle::ResizeUpLeftDownRight,
        CursorStyle::ResizeUpRightDownLeft => gpui::CursorStyle::ResizeUpRightDownLeft,
        CursorStyle::ResizeColumn => gpui::CursorStyle::ResizeColumn,
        CursorStyle::ResizeRow => gpui::CursorStyle::ResizeRow,
        CursorStyle::IBeamCursorForVerticalLayout => {
            gpui::CursorStyle::IBeamCursorForVerticalLayout
        }
        CursorStyle::OperationNotAllowed => gpui::CursorStyle::OperationNotAllowed,
        CursorStyle::DragLink => gpui::CursorStyle::DragLink,
        CursorStyle::DragCopy => gpui::CursorStyle::DragCopy,
        CursorStyle::ContextualMenu => gpui::CursorStyle::ContextualMenu,
    }
}

fn overflow(value: Overflow) -> gpui::Overflow {
    match value {
        Overflow::Visible => gpui::Overflow::Visible,
        Overflow::Clip => gpui::Overflow::Clip,
        Overflow::Hidden => gpui::Overflow::Hidden,
        Overflow::Scroll => gpui::Overflow::Scroll,
    }
}

#[cfg(test)]
#[path = "element_tests.rs"]
mod tests;
