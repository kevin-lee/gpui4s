use std::collections::BTreeSet;
use std::fmt::Debug;
use std::rc::Rc;

use gpui::{Div, div, px, relative, rems, rgba};

use super::*;
use crate::protocol::{
    Command, FlexFactor, Focusability, Fraction, NodeKind, Opacity, Rems, StylePropertyName,
    StyleState,
};
use crate::text_field::{Changed, Field};

fn in_px(value: f32) -> AbsoluteLength {
    AbsoluteLength::InPixels(Pixels::new(value).expect("valid pixels"))
}

fn in_rems(value: f32) -> AbsoluteLength {
    AbsoluteLength::InRems(Rems::new(value).expect("valid rems"))
}

fn part(value: f32) -> DefiniteLength {
    DefiniteLength::Relative(Fraction::new(value).expect("a valid fraction"))
}

fn definite_px(value: f32) -> DefiniteLength {
    DefiniteLength::Absolute(in_px(value))
}

fn length_px(value: f32) -> Length {
    Length::Definite(definite_px(value))
}

fn factor(value: f32) -> FlexFactor {
    FlexFactor::new(value).expect("a valid factor")
}

const COLOR: Color = Color {
    red: 0x11,
    green: 0x22,
    blue: 0x33,
    alpha: 0x44,
};

type Expected = fn(Div) -> Div;

/// Each property, and the method of GPUI that has the same meaning.
fn cases() -> Vec<(StyleProperty, Expected)> {
    use StyleProperty as P;

    vec![
        (P::Display(Display::Flex), |div| div.flex()),
        (P::FlexDirection(FlexDirection::Column), |div| {
            div.flex_col()
        }),
        (P::FlexWrap(FlexWrap::Wrap), |div| div.flex_wrap()),
        (P::FlexGrow(factor(2.0)), |mut div| {
            div.style().flex_grow = Some(2.0);
            div
        }),
        (P::FlexShrink(factor(0.0)), |div| div.flex_shrink_0()),
        (P::FlexBasis(length_px(3.0)), |div| div.flex_basis(px(3.0))),
        (P::AlignItems(AlignItems::Center), |div| div.items_center()),
        (P::AlignSelf(AlignItems::Center), |mut div| {
            div.style().align_self = Some(gpui::AlignItems::Center);
            div
        }),
        (P::AlignContent(AlignContent::Center), |div| {
            div.content_center()
        }),
        (P::JustifyContent(AlignContent::SpaceBetween), |div| {
            div.justify_between()
        }),
        (P::Width(length_px(1.0)), |div| div.w(px(1.0))),
        (P::Height(Length::Definite(part(0.5))), |div| {
            div.h(relative(0.5))
        }),
        (P::MinWidth(length_px(2.0)), |div| div.min_w(px(2.0))),
        (P::MinHeight(length_px(3.0)), |div| div.min_h(px(3.0))),
        (P::MaxWidth(length_px(4.0)), |div| div.max_w(px(4.0))),
        (P::MaxHeight(length_px(5.0)), |div| div.max_h(px(5.0))),
        (P::PaddingTop(definite_px(1.0)), |div| div.pt(px(1.0))),
        (P::PaddingRight(part(0.25)), |div| div.pr(relative(0.25))),
        (P::PaddingBottom(definite_px(3.0)), |div| div.pb(px(3.0))),
        (
            P::PaddingLeft(DefiniteLength::Absolute(in_rems(4.0))),
            |div| div.pl(rems(4.0)),
        ),
        (P::MarginTop(length_px(-1.0)), |div| div.mt(px(-1.0))),
        (P::MarginRight(Length::Auto), |div| div.mr_auto()),
        (P::MarginBottom(length_px(3.0)), |div| div.mb(px(3.0))),
        (P::MarginLeft(length_px(4.0)), |div| div.ml(px(4.0))),
        (P::ColumnGap(definite_px(1.0)), |div| div.gap_x(px(1.0))),
        (P::RowGap(definite_px(2.0)), |div| div.gap_y(px(2.0))),
        (P::BorderTopWidth(in_px(1.0)), |div| div.border_t(px(1.0))),
        (P::BorderRightWidth(in_px(2.0)), |div| div.border_r(px(2.0))),
        (P::BorderBottomWidth(in_px(3.0)), |div| {
            div.border_b(px(3.0))
        }),
        (P::BorderLeftWidth(in_rems(4.0)), |div| {
            div.border_l(rems(4.0))
        }),
        (P::TopLeftRadius(in_px(1.0)), |div| div.rounded_tl(px(1.0))),
        (P::TopRightRadius(in_px(2.0)), |div| div.rounded_tr(px(2.0))),
        (P::BottomRightRadius(in_px(3.0)), |div| {
            div.rounded_br(px(3.0))
        }),
        (P::BottomLeftRadius(in_px(4.0)), |div| {
            div.rounded_bl(px(4.0))
        }),
        (P::Background(COLOR), |div| div.bg(rgba(0x11223344))),
        (P::BorderColor(COLOR), |div| {
            div.border_color(rgba(0x11223344))
        }),
        (P::TextColor(COLOR), |div| div.text_color(rgba(0x11223344))),
        (P::TextSize(in_px(20.0)), |div| div.text_size(px(20.0))),
        (
            P::Opacity(Opacity::new(0.25).expect("a valid opacity")),
            |div| div.opacity(0.25),
        ),
        (P::Cursor(CursorStyle::PointingHand), |div| {
            div.cursor_pointer()
        }),
        (P::OverflowX(Overflow::Hidden), |div| {
            div.overflow_x_hidden()
        }),
        (P::OverflowY(Overflow::Hidden), |div| {
            div.overflow_y_hidden()
        }),
    ]
}

#[test]
fn each_property_sets_what_the_method_of_gpui_sets() {
    let cases = cases();
    let names: BTreeSet<u8> = cases
        .iter()
        .map(|(property, _)| property.name().code())
        .collect();
    let all: BTreeSet<u8> = StylePropertyName::ALL
        .iter()
        .map(|name| name.code())
        .collect();
    assert_eq!(names, all, "each property must have a case");
    assert_eq!(cases.len(), 42);

    for (property, expected) in cases {
        let mut style = StyleRefinement::default();
        apply_style(&mut style, property);
        assert_eq!(&style, expected(div()).style(), "{property:?}");
        assert_ne!(style, StyleRefinement::default(), "{property:?}");
    }
}

fn same_names<A: Copy + Debug, B: Debug>(all: &[A], convert: fn(A) -> B) {
    for &value in all {
        assert_eq!(format!("{value:?}"), format!("{:?}", convert(value)));
    }
}

#[test]
fn each_case_of_an_enum_becomes_the_case_of_gpui_with_the_same_name() {
    same_names(Display::ALL, display);
    same_names(FlexDirection::ALL, flex_direction);
    same_names(FlexWrap::ALL, flex_wrap);
    same_names(AlignItems::ALL, align_items);
    same_names(AlignContent::ALL, align_content);
    same_names(CursorStyle::ALL, cursor_style);
    same_names(Overflow::ALL, overflow);
}

#[test]
fn a_click_keeps_its_source_its_modifiers_and_its_count() {
    use gpui::{Bounds, KeyboardClickEvent, MouseClickEvent, MouseUpEvent, point, size};

    let up = MouseUpEvent {
        position: point(px(1.5), px(2.5)),
        click_count: 2,
        modifiers: gpui::Modifiers {
            alt: true,
            platform: true,
            ..Default::default()
        },
        ..Default::default()
    };
    let mouse = ClickEvent::Mouse(MouseClickEvent {
        up,
        ..Default::default()
    });
    let keyboard = ClickEvent::Keyboard(KeyboardClickEvent {
        bounds: Bounds::new(point(px(10.0), px(20.0)), size(px(30.0), px(40.0))),
        ..Default::default()
    });
    let event = |source, x, y, modifiers, count| Event::Click {
        node: NodeId(7),
        source,
        position: Position {
            x: Pixels::new(x).expect("valid pixels"),
            y: Pixels::new(y).expect("valid pixels"),
        },
        modifiers,
        count: ClickCount::new(count).expect("a valid count"),
    };
    let keys = Modifiers {
        alt: true,
        platform: true,
        ..Default::default()
    };

    assert_eq!(
        click_event(NodeId(7), &mouse),
        event(ClickSource::Mouse, 1.5, 2.5, keys, 2)
    );
    assert_eq!(
        click_event(NodeId(7), &keyboard),
        event(ClickSource::Keyboard, 10.0, 60.0, Modifiers::default(), 1)
    );
}

#[test]
fn the_id_of_an_element_is_the_id_of_its_node() {
    assert_eq!(element_id(NodeId(u64::MAX)), ElementId::Integer(u64::MAX));
}

#[derive(Clone)]
struct NoSink;

impl FieldHost for NoSink {
    fn with_field<A>(&self, _id: NodeId, _body: impl FnOnce(&mut Field) -> A) -> Option<A> {
        None
    }

    fn text_changed(&self, _id: NodeId, _changed: Changed, _cx: &mut App) {}

    fn field_takes_key(&self, _key: &gpui::Keystroke, _window: &Window, _cx: &App) -> bool {
        false
    }
}

impl EventSink for NoSink {
    fn rows(
        &self,
        _list: NodeId,
        _visible: &std::ops::Range<usize>,
        _level: usize,
        _window: &mut Window,
        _cx: &mut App,
    ) -> Vec<(usize, gpui::AnyElement)> {
        Vec::new()
    }

    fn image_drawn(&self, _id: ImageId, _result: Result<(), &str>, _cx: &mut App) {}

    fn emit(&self, _event: Event, _window: &Window, _cx: &mut App) {}

    fn drawing(&self, _id: NodeId, _size: Option<Size<gpui::Pixels>>, _cx: &mut App) -> Drawing {
        Drawing::default()
    }

    fn drag_started(
        &self,
        _dragged: &Dragged,
        _window: &mut Window,
        _cx: &mut App,
    ) -> Size<gpui::Pixels> {
        Size::default()
    }

    fn files_dragged(&self, _files: Rc<[String]>, _window: &mut Window, _cx: &mut App) {}

    fn accepts(&self, _target: NodeId, _dragged: &Dragged) -> bool {
        false
    }

    fn dropped(&self, _target: NodeId, _up: &MouseUpEvent, _window: &mut Window, _cx: &mut App) {}

    fn dragged_copy(
        &self,
        _id: NodeId,
        _size: Size<gpui::Pixels>,
        _window: &mut Window,
        _cx: &mut App,
    ) -> Option<AnyElement> {
        None
    }

    fn with_handles<A>(
        &self,
        _window: &mut Window,
        _cx: &mut App,
        _body: impl FnOnce(&mut Handles) -> A,
    ) -> Option<A> {
        None
    }

    fn layer_drawn(&self, _id: NodeId, _window: &mut Window, _cx: &mut App) {}

    fn pressed_outside(
        &self,
        _id: NodeId,
        _place: Point<gpui::Pixels>,
        _window: &mut Window,
        _cx: &mut App,
    ) {
    }

    fn tooltip_content(
        &self,
        _id: NodeId,
        _level: usize,
        _window: &mut Window,
        _cx: &mut App,
    ) -> Option<gpui::AnyElement> {
        None
    }
}

/// An ID costs time in each frame, so an element gets one only for a state in it.
#[gpui::test]
fn an_element_has_an_id_when_it_or_an_element_below_it_has_state(cx: &mut gpui::TestAppContext) {
    use crate::protocol::{ChildIndex, Listeners};

    let create = |id| Command::CreateNode {
        id: NodeId(id),
        kind: NodeKind::Div,
    };
    let insert = |parent, child| Command::InsertChild {
        parent: NodeId(parent),
        index: ChildIndex::new(0).expect("a valid index"),
        child: NodeId(child),
    };
    let listen = |id, events: &[EventKind]| Command::SetListeners {
        id: NodeId(id),
        events: Listeners::new(events),
    };
    // 1 has the children 2 and 4, and 2 has the child 3.
    let mut empty = RetainedTree::default();
    let commands = vec![
        create(1),
        create(2),
        create(3),
        create(4),
        insert(2, 3),
        insert(1, 4),
        insert(1, 2),
    ];
    empty.apply_all(commands).expect("the commands are valid");
    let with_id = |tree: &RetainedTree| -> Vec<u64> {
        (1..=4)
            .filter(|&id| {
                let mut handles = Handles::default();
                let (element, _) =
                    cx.update(|cx| build_root(tree, NodeId(id), None, &NoSink, &mut handles, cx));
                let mut element = element.expect("the node exists");
                let has_id = element.downcast_mut::<gpui::Stateful<Div>>().is_some();
                assert_ne!(has_id, element.downcast_mut::<Div>().is_some());
                has_id
            })
            .collect()
    };

    let set = |state, property| Command::SetStyle {
        id: NodeId(3),
        state,
        properties: vec![property],
    };
    let clear = |state, name| Command::ClearStyle {
        id: NodeId(3),
        state,
        properties: vec![name],
    };
    let can_have_focus = |focusability| Command::SetFocusability {
        id: NodeId(3),
        focusability,
    };
    let flex = StyleProperty::Display(Display::Flex);

    // A change that needs state, and the one that takes the need away. The ID stays.
    let with_state = [
        (listen(3, &[EventKind::Click]), listen(3, &[])),
        (listen(3, &[EventKind::Hover]), listen(3, &[])),
        (
            set(StyleState::Hover, flex),
            clear(StyleState::Hover, StylePropertyName::Display),
        ),
        (
            set(StyleState::Active, flex),
            clear(StyleState::Active, StylePropertyName::Display),
        ),
        (
            set(StyleState::Base, StyleProperty::OverflowX(Overflow::Scroll)),
            clear(StyleState::Base, StylePropertyName::OverflowX),
        ),
        (
            set(StyleState::Base, StyleProperty::OverflowY(Overflow::Scroll)),
            set(StyleState::Base, StyleProperty::OverflowY(Overflow::Hidden)),
        ),
        (
            can_have_focus(Focusability::Focusable),
            can_have_focus(Focusability::NotFocusable),
        ),
        (
            can_have_focus(Focusability::TabStop { index: 1 }),
            can_have_focus(Focusability::NotFocusable),
        ),
    ];
    for (needs, needs_not) in with_state {
        let mut tree = empty.clone();
        for command in [needs, needs_not] {
            tree.apply_all(vec![command.clone()]).expect("valid");
            assert_eq!(with_id(&tree), [1, 2, 3], "{command:?}");
        }
    }

    let without_state = [
        listen(
            3,
            &[
                EventKind::MouseDown,
                EventKind::MouseUp,
                EventKind::MouseMove,
                EventKind::Scroll,
                EventKind::KeyDown,
                EventKind::KeyUp,
                EventKind::Focus,
                EventKind::Blur,
            ],
        ),
        set(StyleState::Base, flex),
        set(StyleState::Base, StyleProperty::OverflowX(Overflow::Hidden)),
        clear(StyleState::Hover, StylePropertyName::Display),
    ];
    for command in without_state {
        let mut tree = empty.clone();
        tree.apply_all(vec![command.clone()]).expect("valid");
        assert_eq!(with_id(&tree), [] as [u64; 0], "{command:?}");
    }
}
