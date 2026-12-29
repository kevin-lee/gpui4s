//! Builds GPUI elements from the retained tree.

use gpui::{
    AnyElement, ClickEvent, ElementId, InteractiveElement, IntoElement, ParentElement,
    SharedString, Size, StatefulInteractiveElement, StyleRefinement, Styled, Window, div,
};

use crate::protocol::{
    AbsoluteLength, AlignContent, AlignItems, ClickCount, ClickSource, Color, DefiniteLength,
    Display, Event, EventKind, FlexDirection, FlexWrap, Length, Modifiers, NodeId, Pixels,
    Position, StyleProperty,
};
use crate::tree::{Node, RetainedTree};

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

/// Makes the function that a node calls for a click. GPUI keeps it until the next frame.
pub(crate) trait ClickHandlers {
    fn handler(&self, id: NodeId) -> impl Fn(&ClickEvent, &mut Window, &mut gpui::App) + 'static;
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
    handlers: &impl ClickHandlers,
    drawn: &mut Drawn,
) -> Option<AnyElement> {
    build(tree, root, 1, layer, handlers, drawn).map(|built| built.element)
}

struct Built {
    element: AnyElement,
    /// GPUI keeps state for this element or for one below it.
    ///
    /// Today the only state is a press. Each new kind, for example a scroll offset or the focus, must
    /// set it too.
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
    handlers: &impl ClickHandlers,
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
            for property in node.style.values() {
                apply_style(element.style(), *property);
            }
            let mut has_state = node.tracks_clicks;
            for &child in &node.children {
                if let Some(child) = build(tree, child, level + 1, None, handlers, drawn) {
                    has_state |= child.has_state;
                    element = element.child(child.element);
                }
            }
            let element = element.children(layer.map(InputLayer::into_element));
            // Only a build with `test-support` keeps the selector.
            let element = element.debug_selector(|| debug_selector(id));
            let element = if !has_state {
                element.into_any_element()
            } else {
                let element = element.id(element_id(id));
                if node.listeners.contains(EventKind::Click) {
                    element.on_click(handlers.handler(id)).into_any_element()
                } else if node.tracks_clicks {
                    // It only ends a press that started before the listener went away.
                    element.on_click(|_, _, _| {}).into_any_element()
                } else {
                    element.into_any_element()
                }
            };
            Some(Built { element, has_state })
        }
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

/// The event for Scala. GPUI gives finite positions. If it did not, the position would be 0.
pub(crate) fn click_event(node: NodeId, click: &ClickEvent) -> Event {
    let pixels = |value: gpui::Pixels| {
        Pixels::new(f32::from(value))
            .or_else(|| Pixels::new(0.0))
            .expect("0 is a finite number")
    };
    let position = click.position();
    let modifiers = click.modifiers();
    let count = u32::try_from(click.click_count())
        .map_or(ClickCount::MAX, |count| count.min(ClickCount::MAX));
    Event::Click {
        node,
        source: match click {
            ClickEvent::Mouse(_) => ClickSource::Mouse,
            ClickEvent::Keyboard(_) => ClickSource::Keyboard,
            ClickEvent::Touch(_) => ClickSource::Touch,
        },
        position: Position {
            x: pixels(position.x),
            y: pixels(position.y),
        },
        modifiers: Modifiers {
            control: modifiers.control,
            alt: modifiers.alt,
            shift: modifiers.shift,
            platform: modifiers.platform,
            function: modifiers.function,
        },
        count: ClickCount::new(count).expect("the count is not more than the maximum"),
    }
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

#[cfg(test)]
#[path = "element_tests.rs"]
mod tests;
