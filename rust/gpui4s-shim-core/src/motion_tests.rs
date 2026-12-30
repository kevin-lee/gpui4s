//! The values of the styles over time, with no window. `motion_window_tests.rs` has the frames.

use super::*;
use crate::protocol::StylePropertyName as Name;

const NODE: NodeId = NodeId(1);

fn at(millis: u64) -> Duration {
    Duration::from_millis(millis)
}

fn millis(value: u32) -> Millis {
    Millis::new(value).expect("a valid time")
}

fn px(value: f32) -> AbsoluteLength {
    AbsoluteLength::InPixels(Pixels::new(value).expect("a finite number"))
}

fn width(value: f32) -> StyleProperty {
    StyleProperty::Width(Length::Definite(DefiniteLength::Absolute(px(value))))
}

fn opacity(value: f32) -> StyleProperty {
    StyleProperty::Opacity(Opacity::new(value).expect("a valid opacity"))
}

fn color(red: u8, green: u8, blue: u8, alpha: u8) -> Color {
    Color {
        red,
        green,
        blue,
        alpha,
    }
}

fn styled(properties: &[StyleProperty]) -> Frame {
    let mut frame = Frame {
        transition: Some(Transition {
            duration: millis(100),
            easing: Easing::Linear,
        }),
        ..Frame::default()
    };
    for property in properties {
        (frame.styles.base).insert(property.name().code(), *property);
    }
    frame
}

fn animated(animation: Animation) -> Frame {
    Frame {
        animation: Some(animation),
        ..Frame::default()
    }
}

fn animation(repeat: Repeat) -> Animation {
    Animation {
        from: vec![width(0.0)],
        to: vec![width(100.0)],
        duration: millis(100),
        easing: Easing::Linear,
        repeat,
    }
}

/// The value of a property in the frame at a time, and if the window needs one more frame.
fn shown(
    motions: &mut Motions,
    time: u64,
    frame: &Frame,
    name: Name,
) -> (Option<StyleProperty>, bool) {
    motions.start_frame(at(time), false);
    let value = motions.style(NODE, frame).get(&name.code()).copied();
    (value, motions.take_moving())
}

#[test]
fn a_changed_value_moves_to_the_new_value_and_then_stops() {
    let mut motions = Motions::default();
    let (small, large) = (styled(&[width(100.0)]), styled(&[width(200.0)]));
    let mut see = |time, frame: &Frame| shown(&mut motions, time, frame, Name::Width);
    // The first frame of a node has no movement.
    assert_eq!(see(1000, &small), (Some(width(100.0)), false));
    assert_eq!(see(2000, &large), (Some(width(100.0)), true));
    assert_eq!(see(2050, &large), (Some(width(150.0)), true));
    assert_eq!(see(2100, &large), (Some(width(200.0)), false));
    assert_eq!(see(9000, &large), (Some(width(200.0)), false));
}

#[test]
fn a_value_that_changes_during_its_movement_goes_on_from_where_it_is() {
    let mut motions = Motions::default();
    let (small, large) = (styled(&[width(100.0)]), styled(&[width(200.0)]));
    let mut see = |time, frame: &Frame| shown(&mut motions, time, frame, Name::Width);
    see(0, &small);
    see(0, &large);
    assert_eq!(see(50, &small), (Some(width(150.0)), true));
    assert_eq!(see(100, &small), (Some(width(125.0)), true));
    assert_eq!(see(150, &small), (Some(width(100.0)), false));
}

#[test]
fn a_change_of_another_property_does_not_start_a_movement_again() {
    let mut motions = Motions::default();
    let mut see = |time, frame: &Frame| shown(&mut motions, time, frame, Name::Width);
    see(0, &styled(&[width(100.0)]));
    see(0, &styled(&[width(200.0)]));
    let both = styled(&[width(200.0), opacity(0.5)]);
    assert_eq!(see(50, &both), (Some(width(150.0)), true));
    assert_eq!(see(100, &both), (Some(width(200.0)), true));
    assert_eq!(see(150, &both), (Some(width(200.0)), false));
}

#[test]
fn a_value_that_comes_or_goes_moves_from_or_to_what_looks_the_same() {
    let red = color(200, 0, 0, 255);
    let faded = color(200, 0, 0, 128);
    let cases = [
        (opacity(0.0), opacity(0.5)),
        (
            StyleProperty::Background(red),
            StyleProperty::Background(faded),
        ),
        (
            StyleProperty::TopLeftRadius(px(8.0)),
            StyleProperty::TopLeftRadius(px(4.0)),
        ),
        (
            StyleProperty::MarginLeft(Length::Definite(DefiniteLength::Absolute(px(8.0)))),
            StyleProperty::MarginLeft(Length::Definite(DefiniteLength::Absolute(px(4.0)))),
        ),
    ];
    for (value, half) in cases {
        let mut motions = Motions::default();
        let mut see = |time, frame: &Frame| shown(&mut motions, time, frame, value.name());
        see(0, &styled(&[]));
        see(0, &styled(&[value]));
        assert_eq!(see(50, &styled(&[value])), (Some(half), true));
        assert_eq!(see(100, &styled(&[value])), (Some(value), false));
        see(200, &styled(&[]));
        assert_eq!(see(250, &styled(&[])), (Some(half), true));
        assert_eq!(see(300, &styled(&[])), (None, false));
    }
}

#[test]
fn a_value_with_nothing_between_jumps() {
    let rems = Rems::new(2.0).expect("a finite number");
    let in_rems = StyleProperty::Width(Length::Definite(DefiniteLength::Absolute(
        AbsoluteLength::InRems(rems),
    )));
    for other in [in_rems, StyleProperty::Width(Length::Auto)] {
        let mut motions = Motions::default();
        let mut see = |time, frame: &Frame| shown(&mut motions, time, frame, Name::Width);
        see(0, &styled(&[width(100.0)]));
        assert_eq!(see(0, &styled(&[other])), (Some(other), false));
        assert_eq!(see(0, &styled(&[])), (None, false));
    }
}

#[test]
fn a_value_jumps_with_no_transition_with_no_time_and_when_a_person_wants_no_movement() {
    let lasting = |time| {
        Some(Transition {
            duration: millis(time),
            easing: Easing::Linear,
        })
    };
    for (transition, is_reduced) in [(None, false), (lasting(0), false), (lasting(100), true)] {
        let mut motions = Motions::default();
        for value in [width(100.0), width(200.0)] {
            motions.start_frame(at(0), is_reduced);
            let frame = Frame {
                transition,
                ..styled(&[value])
            };
            let style = motions.style(NODE, &frame);
            assert_eq!(style.get(&Name::Width.code()), Some(&value));
            assert!(!motions.take_moving());
        }
    }
}

#[test]
fn an_animation_runs_one_time_and_keeps_its_end() {
    let mut motions = Motions::default();
    let frame = animated(animation(Repeat::Once));
    let mut see = |time, frame: &Frame| shown(&mut motions, time, frame, Name::Width);
    assert_eq!(see(500, &frame), (Some(width(0.0)), true));
    assert_eq!(see(525, &frame), (Some(width(25.0)), true));
    assert_eq!(see(600, &frame), (Some(width(100.0)), false));
    assert_eq!(see(900, &frame), (Some(width(100.0)), false));
    // A different animation starts from its start.
    let other = animated(Animation {
        to: vec![width(50.0)],
        ..animation(Repeat::Once)
    });
    assert_eq!(see(950, &other), (Some(width(0.0)), true));
    assert_eq!(see(1000, &other), (Some(width(25.0)), true));
    assert_eq!(see(1000, &Frame::default()), (None, false));
}

#[test]
fn an_animation_repeats_from_its_start_or_back_and_forth() {
    let cases = [
        (Repeat::Loop, [25.0, 75.0, 25.0, 75.0]),
        (Repeat::Alternate, [25.0, 75.0, 75.0, 25.0]),
    ];
    for (repeat, expected) in cases {
        let mut motions = Motions::default();
        let frame = animated(animation(repeat));
        let mut see = |time| shown(&mut motions, time, &frame, Name::Width);
        see(0);
        for (time, value) in [25, 75, 125, 175].into_iter().zip(expected) {
            assert_eq!(
                see(time),
                (Some(width(value)), true),
                "{repeat:?} at {time}"
            );
        }
    }
}

#[test]
fn an_animation_uses_the_style_for_the_side_that_it_does_not_have() {
    let only = |from: Vec<StyleProperty>, to: Vec<StyleProperty>| Animation {
        from,
        to,
        ..animation(Repeat::Once)
    };
    let cases = [
        (only(vec![opacity(0.0)], vec![]), None, opacity(0.5)),
        (
            only(vec![opacity(0.0)], vec![]),
            Some(opacity(0.5)),
            opacity(0.25),
        ),
        (
            only(vec![], vec![width(0.0)]),
            Some(width(50.0)),
            width(25.0),
        ),
    ];
    for (animation, base, half) in cases {
        let mut motions = Motions::default();
        let mut frame = animated(animation);
        if let Some(property) = base {
            (frame.styles.base).insert(property.name().code(), property);
        }
        shown(&mut motions, 0, &frame, half.name());
        let (value, _) = shown(&mut motions, 50, &frame, half.name());
        assert_eq!(value, Some(half));
    }
}

#[test]
fn an_animation_with_no_time_or_no_movement_needs_no_frame() {
    let no_time = |repeat| Animation {
        duration: millis(0),
        ..animation(repeat)
    };
    let cases = [
        (no_time(Repeat::Once), false, 100.0),
        (no_time(Repeat::Loop), false, 100.0),
        (no_time(Repeat::Alternate), false, 100.0),
        (animation(Repeat::Once), true, 100.0),
        (animation(Repeat::Loop), true, 0.0),
        (animation(Repeat::Alternate), true, 0.0),
    ];
    for (animation, is_reduced, value) in cases {
        let mut motions = Motions::default();
        motions.start_frame(at(0), is_reduced);
        let frame = animated(animation);
        let style = motions.style(NODE, &frame);
        assert_eq!(style.get(&Name::Width.code()), Some(&width(value)));
        assert!(!motions.take_moving());
    }
}

#[test]
fn each_easing_starts_at_0_ends_at_1_and_never_goes_back() {
    for easing in Easing::ALL {
        let steps: Vec<f32> = (0..=20)
            .map(|step| ease(*easing, step as f32 / 20.0))
            .collect();
        assert_eq!((steps[0], steps[20]), (0.0, 1.0), "{easing:?}");
        assert!(steps.windows(2).all(|pair| pair[0] < pair[1]), "{easing:?}");
    }
    let middle = |easing| ease(easing, 0.5);
    assert!(middle(Easing::EaseIn) < 0.5 && middle(Easing::EaseOut) > 0.5);
    assert_eq!(middle(Easing::EaseInOut), 0.5);
}

#[test]
fn each_easing_has_its_own_curve() {
    let curve = |easing| [0.25, 0.5, 0.75].map(|progress| ease(easing, progress));
    assert_eq!(curve(Easing::Linear), [0.25, 0.5, 0.75]);
    assert_eq!(curve(Easing::EaseIn), [0.015_625, 0.125, 0.421_875]);
    assert_eq!(curve(Easing::EaseOut), [0.578_125, 0.875, 0.984_375]);
    assert_eq!(curve(Easing::EaseInOut), [0.0625, 0.5, 0.9375]);
}

#[test]
fn a_transparent_color_gives_no_color_to_the_values_between() {
    let black = color(0, 0, 0, 0);
    let red = color(200, 0, 0, 255);
    assert_eq!(black.blend(red, 0.5), Some(color(200, 0, 0, 128)));
    let (dark, light) = (color(0, 10, 20, 255), color(100, 20, 40, 255));
    assert_eq!(dark.blend(light, 0.5), Some(color(50, 15, 30, 255)));
}

#[test]
fn the_largest_numbers_have_a_value_between_them() {
    let (low, high) = (width(f32::MIN), width(f32::MAX));
    for progress in [0.0, 0.3, 1.0] {
        assert!(blend(low, high, progress).is_some());
        assert!(blend(high, high, progress).is_some());
    }
}

#[test]
fn a_node_that_is_gone_is_forgotten() {
    let mut motions = Motions::default();
    motions.style(NODE, &styled(&[width(1.0)]));
    assert_eq!(motions.nodes.len(), 1);
    motions.retain(&RetainedTree::default());
    assert!(motions.nodes.is_empty());
}
