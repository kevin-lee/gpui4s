//! Builds GPUI elements from the retained tree.

use gpui::{
    AnyElement, App, ClickEvent, Div, ElementId, InteractiveElement, IntoElement, MouseDownEvent,
    MouseMoveEvent, MouseUpEvent, ParentElement, Point, ScrollEvent, SharedString, Size, Stateful,
    StatefulInteractiveElement, StyleRefinement, Styled, Window, div,
};

use crate::protocol::{
    AbsoluteLength, AlignContent, AlignItems, ClickCount, ClickSource, Color, CursorStyle,
    DefiniteLength, Display, Event, EventKind, FlexDirection, FlexWrap, HoverEvent, Length, Lines,
    Listeners, Modifiers, MouseButton, NodeId, Overflow, Pixels, Position, ScrollDelta,
    StyleProperty,
};
use crate::tree::{DivNode, Node, RetainedTree, StyleTable};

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
    /// The texts, from the root down and from the first child to the last.
    #[cfg(any(test, feature = "drawn-texts"))]
    pub texts: Vec<String>,
}

/// Gets the events of the nodes. GPUI keeps the copies of it until the next frame.
pub(crate) trait EventSink: Clone + 'static {
    fn emit(&self, event: Event, window: &Window, cx: &mut App);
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
    drawn: &mut Drawn,
) -> Option<AnyElement> {
    build(tree, root, 1, layer, sink, drawn).map(|built| built.element)
}

struct Built {
    element: AnyElement,
    /// GPUI keeps state for this element or for one below it. `DivNode::has_state` has the kinds of
    /// state. Each new kind, for example the focus, must set it too.
    has_state: bool,
}

/// Builds the element of a node and of everything below it.
///
/// GPUI stores the state of an element under its ID and the IDs of all elements around it. So each
/// element with state below it has an ID, also without a listener. Then a listener that comes or goes
/// changes no ID around a state. An element with no state in it needs no ID, and an ID costs time in
/// each frame.
///
/// It is recursive, and [`MAX_DRAWN_LEVELS`] limits its depth.
fn build(
    tree: &RetainedTree,
    id: NodeId,
    level: usize,
    layer: Option<InputLayer>,
    sink: &impl EventSink,
    drawn: &mut Drawn,
) -> Option<Built> {
    if level > MAX_DRAWN_LEVELS {
        drawn.too_deep = true;
        return None;
    }
    match tree.node(id)? {
        Node::Text(text) => {
            #[cfg(any(test, feature = "drawn-texts"))]
            drawn.texts.push(text.clone());
            // A text has no style. GPUI gives it the text style of the elements around it.
            Some(Built {
                element: SharedString::from(text.clone()).into_any_element(),
                has_state: false,
            })
        }
        Node::Div(node) => {
            let mut element = div();
            refine(element.style(), &node.styles.base);
            let mut has_state = node.has_state;
            for &child in &node.children {
                if let Some(child) = build(tree, child, level + 1, None, sink, drawn) {
                    has_state |= child.has_state;
                    element = element.child(child.element);
                }
            }
            let mut element = element.children(layer.map(InputLayer::into_element));
            listen(&mut element, id, node.listeners, sink);
            // Only a build with `test-support` keeps the selector.
            let element = element.debug_selector(|| debug_selector(id));
            let element = if has_state {
                with_state(element.id(element_id(id)), id, node, sink).into_any_element()
            } else {
                element.into_any_element()
            };
            Some(Built { element, has_state })
        }
    }
}

/// Adds the listeners that need no state in GPUI.
fn listen(element: &mut Div, id: NodeId, listeners: Listeners, sink: &impl EventSink) {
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
}

/// Adds what needs state in GPUI: clicks, the hover event, and the styles of the states.
fn with_state(
    mut element: Stateful<Div>,
    id: NodeId,
    node: &DivNode,
    sink: &impl EventSink,
) -> Stateful<Div> {
    if node.listeners.contains(EventKind::Click) {
        let sink = sink.clone();
        element = element
            .on_click(move |click, window, cx| sink.emit(click_event(id, click), window, cx));
    } else if node.tracks_clicks {
        // It only ends a press that started before the listener went away.
        element = element.on_click(|_, _, _| {});
    }
    if node.listeners.contains(EventKind::Hover) {
        let sink = sink.clone();
        element = element.on_hover(move |&is_hovered, window, cx| {
            let event = if is_hovered {
                HoverEvent::Entered
            } else {
                HoverEvent::Left
            };
            sink.emit(Event::Hover { node: id, event }, window, cx);
        });
    }
    // GPUI looks for the mouse over an element only when the element needs the mouse, and an active
    // style alone does not count (`should_insert_hitbox`). So it gets a hover style too, which can be
    // empty.
    if !node.styles.hover.is_empty() || !node.styles.active.is_empty() {
        element = element.hover(|style| refined(style, &node.styles.hover));
    }
    if !node.styles.active.is_empty() {
        element = element.active(|style| refined(style, &node.styles.active));
    }
    element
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
fn pixels(value: gpui::Pixels) -> Pixels {
    Pixels::new(f32::from(value))
        .or_else(|| Pixels::new(0.0))
        .expect("0 is a finite number")
}

fn lines(value: f32) -> Lines {
    Lines::new(value)
        .or_else(|| Lines::new(0.0))
        .expect("0 is a finite number")
}

fn position(point: Point<gpui::Pixels>) -> Position {
    Position {
        x: pixels(point.x),
        y: pixels(point.y),
    }
}

fn modifiers(modifiers: gpui::Modifiers) -> Modifiers {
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

fn refine(style: &mut StyleRefinement, properties: &StyleTable) {
    for property in properties.values() {
        apply_style(style, *property);
    }
}

fn refined(mut style: StyleRefinement, properties: &StyleTable) -> StyleRefinement {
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

fn absolute(value: AbsoluteLength) -> gpui::AbsoluteLength {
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

fn color(value: Color) -> gpui::Rgba {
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
