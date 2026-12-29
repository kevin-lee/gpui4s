use std::collections::BTreeSet;
use std::fmt::Debug;

use gpui::{Div, div, px, relative, rems, rgba};

use super::*;
use crate::protocol::{FlexFactor, Fraction, Rems, StylePropertyName};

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
    assert_eq!(cases.len(), 38);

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

struct NoHandlers;

impl ClickHandlers for NoHandlers {
    fn handler(&self, _id: NodeId) -> impl Fn(&ClickEvent, &mut Window, &mut gpui::App) + 'static {
        |_, _, _| {}
    }
}

/// An ID costs time in each frame, so an element gets one only for a state in it.
#[test]
fn an_element_has_an_id_when_it_or_an_element_below_it_tracks_clicks() {
    use crate::protocol::{ChildIndex, Command, Listeners, NodeKind};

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
    let mut tree = RetainedTree::default();
    let commands = vec![
        create(1),
        create(2),
        create(3),
        create(4),
        insert(2, 3),
        insert(1, 4),
        insert(1, 2),
    ];
    tree.apply_all(commands).expect("the commands are valid");
    let with_id = |tree: &RetainedTree| -> Vec<u64> {
        (1..=4)
            .filter(|&id| {
                let mut element =
                    build_root(tree, NodeId(id), None, &NoHandlers, &mut Drawn::default())
                        .expect("the node exists");
                let has_id = element.downcast_mut::<gpui::Stateful<Div>>().is_some();
                assert_ne!(has_id, element.downcast_mut::<Div>().is_some());
                has_id
            })
            .collect()
    };

    assert_eq!(with_id(&tree), [] as [u64; 0]);
    for events in [&[EventKind::Click] as &[EventKind], &[]] {
        tree.apply_all(vec![listen(3, events)])
            .expect("the command is valid");
        assert_eq!(with_id(&tree), [1, 2, 3], "{events:?}");
    }
}
