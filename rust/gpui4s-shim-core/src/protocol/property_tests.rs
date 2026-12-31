use proptest::collection::vec;
use proptest::prelude::*;

pub(crate) use super::style::any_style_property;
use super::test_codec::{decode_events, encode_commands};
use super::*;

/// Gives each bit pattern of an `f32` that is finite, and the limits more often.
fn any_finite() -> impl Strategy<Value = f32> {
    prop_oneof![
        8 => any::<u32>()
            .prop_map(f32::from_bits)
            .prop_filter("the number must be finite", |value| value.is_finite()),
        1 => prop::sample::select(vec![0.0, -0.0, f32::MAX, f32::MIN, f32::from_bits(1)]),
    ]
}

/// Implements `Arbitrary`, which `any::<Type>()` uses.
macro_rules! arbitrary {
    ($($name:ty => $strategy:expr;)*) => {$(
        impl Arbitrary for $name {
            type Parameters = ();
            type Strategy = BoxedStrategy<Self>;

            fn arbitrary_with(_: ()) -> BoxedStrategy<Self> {
                $strategy.boxed()
            }
        }
    )*};
}

fn valid<A>(value: Option<A>) -> A {
    value.expect("the strategy must give valid numbers")
}

fn one_of<A: Copy + std::fmt::Debug + 'static>(values: &'static [A]) -> impl Strategy<Value = A> {
    prop::sample::select(values)
}

/// With at most 3 levels of submenus.
fn any_menu_item() -> impl Strategy<Value = MenuItem> {
    let line = prop_oneof![
        Just(MenuItem::Separator),
        (any::<(String, String)>(), one_of(MenuMark::ALL)).prop_map(|((label, action), mark)| {
            MenuItem::Call {
                label,
                action,
                mark,
            }
        }),
        (any::<String>(), one_of(MenuCommand::ALL))
            .prop_map(|(label, command)| MenuItem::Standard { label, command }),
    ];
    line.prop_recursive(3, 12, 4, |item| {
        (any::<String>(), vec(item, 0..4)).prop_map(|(title, items)| MenuItem::Submenu {
            menu: Menu { title, items },
        })
    })
}

arbitrary! {
    NodeId => any::<u64>().prop_map(NodeId);
    WindowId => any::<u64>().prop_map(WindowId);
    ImageId => any::<u64>().prop_map(ImageId);
    TextRevision => any::<u64>().prop_map(TextRevision);
    RequestId => any::<u64>().prop_map(RequestId);
    ClipboardResult => prop_oneof![
        Just(ClipboardResult::NoText),
        any::<String>().prop_map(|text| ClipboardResult::Text { text }),
        Just(ClipboardResult::Unavailable),
        any::<String>().prop_map(|message| ClipboardResult::Denied { message }),
    ];
    PathsResult => prop_oneof![
        Just(PathsResult::Cancelled),
        vec(any::<String>(), 0..4).prop_map(|items| PathsResult::Chosen { items }),
        Just(PathsResult::Unavailable),
        any::<String>().prop_map(|path| PathsResult::NotUnicode { path }),
        any::<String>().prop_map(|message| PathsResult::Failed { message }),
        Just(PathsResult::NotAllowed),
    ];
    FilesResult => prop_oneof![
        Just(FilesResult::Cancelled),
        vec(any::<PickedFile>(), 0..4).prop_map(|items| FilesResult::Chosen { items }),
        Just(FilesResult::Unavailable),
        any::<String>().prop_map(|path| FilesResult::NotUnicode { path }),
        any::<String>().prop_map(|message| FilesResult::Failed { message }),
        Just(FilesResult::NotAllowed),
    ];
    FileSize => (0..=FileSize::MAX).prop_map(|value| valid(FileSize::new(value)));
    FilePlace => prop_oneof![
        any::<String>().prop_map(|path| FilePlace::Path { path }),
        any::<(u64, String)>().prop_map(|(id, name)| FilePlace::Browser { id: FileId(id), name }),
    ];
    PickedFile => (any::<FilePlace>(), any::<FileSize>(), one_of(FileKind::ALL))
        .prop_map(|(place, size, kind)| PickedFile { place, size, kind });
    OpenOptions => (one_of(PathCount::ALL), any::<Option<String>>())
        .prop_map(|(count, button_label)| OpenOptions { count, button_label });
    SaveOptions => any::<(Option<String>, Option<String>)>()
        .prop_map(|(folder, name)| SaveOptions { folder, name });
    Menu => (any::<String>(), vec(any_menu_item(), 0..4))
        .prop_map(|(title, items)| Menu { title, items });
    ImageStyle => (one_of(ObjectFit::ALL), one_of(ImageColors::ALL))
        .prop_map(|(object_fit, colors)| ImageStyle { object_fit, colors });
    ImageSource => prop_oneof![
        (one_of(ImageFormat::ALL), vec(any::<u8>(), 0..40))
            .prop_map(|(format, bytes)| ImageSource::Bytes { format, bytes: bytes.into() }),
        any::<String>().prop_map(|uri| ImageSource::Uri { uri: uri.into() }),
    ];
    Pixels => any_finite().prop_map(|value| valid(Pixels::new(value)));
    Rems => any_finite().prop_map(|value| valid(Rems::new(value)));
    Fraction => any_finite().prop_map(|value| valid(Fraction::new(value)));
    FlexFactor => any_finite().prop_map(|value| valid(FlexFactor::new(value.abs())));
    ChildIndex => (0..=ChildIndex::MAX).prop_map(|value| valid(ChildIndex::new(value)));
    RowIndex => (0..=RowIndex::MAX).prop_map(|value| valid(RowIndex::new(value)));
    RowCount => (0..=RowCount::MAX).prop_map(|value| valid(RowCount::new(value)));
    ClickCount => (0..=ClickCount::MAX).prop_map(|value| valid(ClickCount::new(value)));
    Opacity => any_finite().prop_map(|value| valid(Opacity::new(value.abs().min(1.0))));
    Lines => any_finite().prop_map(|value| valid(Lines::new(value)));
    CursorStyle => one_of(CursorStyle::ALL);
    Overflow => one_of(Overflow::ALL);
    Display => one_of(Display::ALL);
    FlexDirection => one_of(FlexDirection::ALL);
    FlexWrap => one_of(FlexWrap::ALL);
    AlignItems => one_of(AlignItems::ALL);
    AlignContent => one_of(AlignContent::ALL);
    Color => any::<[u8; 4]>()
        .prop_map(|[red, green, blue, alpha]| Color { red, green, blue, alpha });
    AbsoluteLength => prop_oneof![
        any::<Pixels>().prop_map(AbsoluteLength::InPixels),
        any::<Rems>().prop_map(AbsoluteLength::InRems),
    ];
    DefiniteLength => prop_oneof![
        any::<AbsoluteLength>().prop_map(DefiniteLength::Absolute),
        any::<Fraction>().prop_map(DefiniteLength::Relative),
    ];
    Length => prop_oneof![
        4 => any::<DefiniteLength>().prop_map(Length::Definite),
        1 => Just(Length::Auto),
    ];
    Listeners => vec(one_of(EventKind::ALL), 0..=EventKind::ALL.len())
        .prop_map(|events| Listeners::new(&events));
    Position => any::<(Pixels, Pixels)>().prop_map(|(x, y)| Position { x, y });
    ScrollDelta => prop_oneof![
        any::<(Pixels, Pixels)>().prop_map(|(x, y)| ScrollDelta::InPixels { x, y }),
        any::<(Lines, Lines)>().prop_map(|(x, y)| ScrollDelta::InLines { x, y }),
    ];
    Focusability => prop_oneof![
        Just(Focusability::NotFocusable),
        Just(Focusability::Focusable),
        any::<i32>().prop_map(|index| Focusability::TabStop { index }),
    ];
    Keystroke => any::<(String, Option<String>, Modifiers)>()
        .prop_map(|(key, key_char, modifiers)| Keystroke { key, key_char, modifiers });
    Modifiers => any::<[bool; 5]>().prop_map(|[control, alt, shift, platform, function]| {
        Modifiers { control, alt, shift, platform, function }
    });
    KeyBinding => any::<(String, Modifiers, bool, String)>().prop_map(
        |(key, modifiers, secondary, action)| {
            KeyBinding { shortcut: Shortcut { key, modifiers, secondary }, action }
        }
    );
    Placement => prop_oneof![
        (one_of(Side::ALL), one_of(Alignment::ALL), any::<Pixels>())
            .prop_map(|(side, alignment, gap)| Placement::Beside { side, alignment, gap }),
        any::<Position>().prop_map(|position| Placement::At { position }),
    ];
    Layer => prop_oneof![
        Just(Layer::InLayout),
        any::<Placement>().prop_map(|placement| Layer::Popup { placement }),
        any::<Placement>().prop_map(|placement| Layer::Menu { placement }),
        Just(Layer::Tooltip),
    ];
    Millis => (0..=Millis::MAX).prop_map(|value| valid(Millis::new(value)));
    Transition => (any::<Millis>(), one_of(Easing::ALL))
        .prop_map(|(duration, easing)| Transition { duration, easing });
    Animation => (
        vec(any_style_property(), 0..6),
        vec(any_style_property(), 0..6),
        any::<Millis>(),
        one_of(Easing::ALL),
        one_of(Repeat::ALL),
    ).prop_map(|(from, to, duration, easing, repeat)| {
        Animation { from, to, duration, easing, repeat }
    });
    PathStep => prop_oneof![
        any::<Position>().prop_map(PathStep::MoveTo),
        any::<Position>().prop_map(PathStep::LineTo),
        any::<(Position, Position)>()
            .prop_map(|(end, control)| PathStep::CurveTo { end, control }),
        any::<(Position, Position, Position)>().prop_map(
            |(end, first_control, second_control)| {
                PathStep::CubicTo { end, first_control, second_control }
            }
        ),
        (any::<(Position, Pixels)>(), one_of(ArcSize::ALL), one_of(ArcDirection::ALL)).prop_map(
            |((end, radius), size, direction)| PathStep::ArcTo { end, radius, size, direction }
        ),
        Just(PathStep::Close),
    ];
    Border => any::<(Pixels, Color)>().prop_map(|(width, color)| Border { width, color });
    Paint => prop_oneof![
        any::<(Position, Pixels, Pixels, Pixels, Option<Color>, Option<Border>)>().prop_map(
            |(origin, width, height, radius, background, border)| {
                Paint::Rectangle { origin, width, height, radius, background, border }
            }
        ),
        (vec(any::<PathStep>(), 0..6), any::<Color>())
            .prop_map(|(path, color)| Paint::Fill { path, color }),
        (vec(any::<PathStep>(), 0..6), any::<Pixels>(), any::<Color>())
            .prop_map(|(path, width, color)| Paint::Stroke { path, width, color }),
        (
            any::<(String, Position, Option<AbsoluteLength>, Option<Color>)>(),
            one_of(TextAlign::ALL),
        ).prop_map(|((content, position, size, color), align)| {
            Paint::Text { content, position, align, size, color }
        }),
    ];
    Command => prop_oneof![
        (any::<NodeId>(), one_of(NodeKind::ALL))
            .prop_map(|(id, kind)| Command::CreateNode { id, kind }),
        any::<NodeId>().prop_map(|id| Command::RemoveNode { id }),
        any::<(NodeId, ChildIndex, NodeId)>()
            .prop_map(|(parent, index, child)| Command::InsertChild { parent, index, child }),
        any::<(NodeId, ChildIndex, ChildIndex)>()
            .prop_map(|(parent, from, to)| Command::MoveChild { parent, from, to }),
        any::<(NodeId, NodeId)>()
            .prop_map(|(parent, child)| Command::RemoveChild { parent, child }),
        any::<(NodeId, String)>().prop_map(|(id, text)| Command::SetText { id, text }),
        (any::<NodeId>(), one_of(StyleState::ALL), vec(any_style_property(), 0..20))
            .prop_map(|(id, state, properties)| Command::SetStyle { id, state, properties }),
        (any::<NodeId>(), one_of(StyleState::ALL), vec(one_of(StylePropertyName::ALL), 0..20))
            .prop_map(|(id, state, properties)| Command::ClearStyle { id, state, properties }),
        any::<(NodeId, Listeners)>()
            .prop_map(|(id, events)| Command::SetListeners { id, events }),
        any::<(NodeId, Focusability)>()
            .prop_map(|(id, focusability)| Command::SetFocusability { id, focusability }),
        any::<NodeId>().prop_map(|id| Command::FocusNode { id }),
        any::<(NodeId, ImageId)>().prop_map(|(id, image)| Command::SetImage { id, image }),
        any::<(NodeId, ImageStyle)>()
            .prop_map(|(id, style)| Command::SetImageStyle { id, style }),
        (any::<(NodeId, TextRevision, String)>(), one_of(TextUpdate::ALL)).prop_map(
            |((id, revision, text), update)| Command::SetFieldText { id, revision, update, text }
        ),
        any::<(NodeId, String)>().prop_map(|(id, text)| Command::SetPlaceholder { id, text }),
        (any::<(NodeId, RowCount, AbsoluteLength)>(), vec(any::<RowIndex>(), 0..20)).prop_map(
            |((id, count, height), indexes)| Command::SetRows { id, count, height, indexes }
        ),
        (any::<NodeId>(), vec(any::<String>(), 0..4))
            .prop_map(|(id, actions)| Command::SetActions { id, actions }),
        any::<(NodeId, Layer)>().prop_map(|(id, layer)| Command::SetLayer { id, layer }),
        any::<(NodeId, Option<Transition>)>()
            .prop_map(|(id, transition)| Command::SetTransition { id, transition }),
        any::<(NodeId, Option<Animation>)>()
            .prop_map(|(id, animation)| Command::SetAnimation { id, animation }),
        (any::<(NodeId, Option<String>)>(), vec(any::<String>(), 0..4))
            .prop_map(|((id, drag), drops)| Command::SetDragDrop { id, drag, drops }),
        (any::<NodeId>(), vec(any::<Paint>(), 0..6))
            .prop_map(|(id, paints)| Command::SetDrawing { id, paints }),
        vec(any::<KeyBinding>(), 0..4).prop_map(|bindings| Command::SetKeyBindings { bindings }),
        vec(any::<Menu>(), 0..3).prop_map(|menus| Command::SetMenus { menus }),
        (any::<(RequestId, OpenOptions)>(), one_of(PathKind::ALL)).prop_map(
            |((request, options), kind)| Command::ChoosePaths { request, kind, options }
        ),
        any::<(RequestId, SaveOptions)>()
            .prop_map(|(request, options)| Command::ChooseSavePath { request, options }),
        any::<String>().prop_map(|text| Command::WriteClipboard { text }),
        any::<RequestId>().prop_map(|request| Command::ReadClipboard { request }),
        any::<(ImageId, ImageSource)>()
            .prop_map(|(id, source)| Command::AddImage { id, source }),
        any::<ImageId>().prop_map(|id| Command::RemoveImage { id }),
        any::<(WindowId, bool, String, Pixels, Pixels, Option<(Pixels, Pixels)>, NodeId)>().prop_map(
            |(id, is_main, title, width, height, minimum, root_node)| Command::OpenWindow {
                id,
                role: if is_main { WindowRole::Main } else { WindowRole::Extra },
                options: WindowOptions {
                    title,
                    width,
                    height,
                    minimum: minimum.map(|(width, height)| WindowSize { width, height }),
                },
                root_node,
            }
        ),
        any::<WindowId>().prop_map(|id| Command::CloseWindow { id }),
        any::<(WindowId, String)>()
            .prop_map(|(id, title)| Command::SetWindowTitle { id, title }),
        any::<WindowId>().prop_map(|id| Command::BringWindowToFront { id }),
        Just(Command::Quit),
        any::<[String; 4]>().prop_map(|[message, detail, wait_label, quit_label]| {
            Command::SetCloseQuestion {
                question: CloseQuestion { message, detail, wait_label, quit_label },
            }
        }),
        Just(Command::ClearCloseQuestion),
        Just(Command::AskBeforeQuit),
    ];
    Event => prop_oneof![
        (
            any::<NodeId>(),
            one_of(ClickSource::ALL),
            any::<Position>(),
            any::<Modifiers>(),
            any::<ClickCount>(),
        )
            .prop_map(|(node, source, position, modifiers, count)| Event::Click {
                node,
                source,
                position,
                modifiers,
                count,
            }),
        (
            any::<NodeId>(),
            one_of(MouseButton::ALL),
            any::<Position>(),
            any::<Modifiers>(),
            any::<ClickCount>(),
            any::<bool>(),
        )
            .prop_map(|(node, button, position, modifiers, count, down)| if down {
                Event::MouseDown { node, button, position, modifiers, count }
            } else {
                Event::MouseUp { node, button, position, modifiers, count }
            }),
        (
            any::<NodeId>(),
            any::<Position>(),
            prop::option::of(one_of(MouseButton::ALL)),
            any::<Modifiers>(),
        )
            .prop_map(|(node, position, pressed, modifiers)| Event::MouseMove {
                node,
                position,
                pressed,
                modifiers,
            }),
        (any::<NodeId>(), one_of(HoverEvent::ALL))
            .prop_map(|(node, event)| Event::Hover { node, event }),
        any::<(NodeId, Position, ScrollDelta, Modifiers)>().prop_map(
            |(node, position, delta, modifiers)| Event::Scroll { node, position, delta, modifiers }
        ),
        (any::<NodeId>(), any::<Keystroke>(), one_of(KeyPress::ALL))
            .prop_map(|(node, keystroke, press)| Event::KeyDown { node, keystroke, press }),
        any::<(NodeId, Keystroke)>()
            .prop_map(|(node, keystroke)| Event::KeyUp { node, keystroke }),
        any::<NodeId>().prop_map(|node| Event::Focus { node }),
        any::<NodeId>().prop_map(|node| Event::Blur { node }),
        any::<(NodeId, TextRevision, String)>()
            .prop_map(|(node, revision, text)| Event::TextChanged { node, revision, text }),
        (any::<(NodeId, RowIndex, RowCount)>(), vec(any::<NodeId>(), 0..5)).prop_map(
            |((node, first, count), keep)| Event::RowsNeeded { node, first, count, keep }
        ),
        any::<((NodeId, NodeId), (Position, Position), (Pixels, Pixels), Modifiers)>().prop_map(
            |((target, source), (position, origin), (width, height), modifiers)| Event::Dropped {
                target,
                source,
                position,
                origin,
                width,
                height,
                modifiers,
            }
        ),
        (
            (any::<NodeId>(), vec(any::<PickedFile>(), 0..4)),
            any::<((Position, Position), (Pixels, Pixels), Modifiers)>(),
        ).prop_map(
            |((target, files), ((position, origin), (width, height), modifiers))| {
                Event::FilesDropped { target, files, position, origin, width, height, modifiers }
            }
        ),
        any::<(NodeId, Pixels, Pixels)>()
            .prop_map(|(node, width, height)| Event::CanvasResized { node, width, height }),
        any::<(NodeId, String)>()
            .prop_map(|(node, action)| Event::ActionCalled { node, action }),
        any::<NodeId>().prop_map(|node| Event::Dismissed { node }),
        any::<(RequestId, ClipboardResult)>()
            .prop_map(|(request, result)| Event::ClipboardRead { request, result }),
        any::<(RequestId, PathsResult)>()
            .prop_map(|(request, result)| Event::PathsChosen { request, result }),
        any::<(RequestId, FilesResult)>()
            .prop_map(|(request, result)| Event::FilesChosen { request, result }),
        any::<WindowId>().prop_map(|id| Event::WindowOpened { id }),
        any::<WindowId>().prop_map(|id| Event::WindowClosed { id }),
        any::<WindowId>().prop_map(|id| Event::WindowCloseRequested { id }),
        any::<(WindowId, String)>().prop_map(|(id, message)| Event::WindowNotOpened { id, message }),
        any::<(WindowId, String)>().prop_map(|(id, message)| Event::StartFailed {
            failure: StartFailure::WindowNotOpened { id, message },
        }),
        any::<String>().prop_map(|message| Event::StartFailed {
            failure: StartFailure::FontNotLoaded { message },
        }),
        Just(Event::CloseDelayed),
        any::<(ImageId, String)>()
            .prop_map(|(id, message)| Event::ImageFailed { id, message }),
    ];
}

fn batch<A>(messages: Vec<A>) -> Batch<A> {
    Batch {
        messages,
        skipped: Vec::new(),
    }
}

/// One change of a batch: put a byte at a place, and cut the batch after a place.
fn change(mut bytes: Vec<u8>, at: prop::sample::Index, byte: u8, cut: Option<usize>) -> Vec<u8> {
    let at = at.index(bytes.len());
    bytes[at] = byte;
    if let Some(cut) = cut {
        bytes.truncate(cut);
    }
    bytes
}

proptest! {
    #[test]
    fn a_batch_of_commands_round_trips(commands in vec(any::<Command>(), 0..20)) {
        let bytes = encode_commands(&commands);
        let decoded = decode_commands(&bytes);

        prop_assert_eq!(&decoded, &Ok(batch(commands)));
        // `==` says that 0.0 and -0.0 are equal, and the bytes do not.
        prop_assert_eq!(encode_commands(&decoded.unwrap().messages), bytes);
    }

    #[test]
    fn a_batch_of_events_round_trips(events in vec(any::<Event>(), 0..20)) {
        let bytes = encode_events(&events);
        let decoded = decode_events(&bytes);

        prop_assert_eq!(&decoded, &Ok(batch(events)));
        prop_assert_eq!(encode_events(&decoded.unwrap().messages), bytes);
    }

    #[test]
    fn each_cut_off_batch_gives_an_error(
        commands in vec(any::<Command>(), 1..5),
        cut in any::<prop::sample::Index>(),
    ) {
        let bytes = encode_commands(&commands);
        let cut = cut.index(bytes.len());

        let is_typed = matches!(
            decode_commands(&bytes[..cut]),
            Err(ProtocolError::CutOff { .. } | ProtocolError::LengthTooLarge { .. })
        );
        prop_assert!(is_typed);
    }

    #[test]
    fn a_changed_batch_never_makes_the_decoder_panic(
        commands in vec(any::<Command>(), 1..5),
        at in any::<prop::sample::Index>(),
        byte in any::<u8>(),
        cut in prop::option::of(0_usize..200),
    ) {
        let bytes = change(encode_commands(&commands), at, byte, cut);

        if let Ok(decoded) = decode_commands(&bytes) {
            prop_assert!(decoded.messages.len() + decoded.skipped.len() <= commands.len());
        }
    }

    #[test]
    fn random_bytes_after_the_header_never_make_the_decoder_panic(
        count in 0_u32..4,
        code in 0_u16..0x90,
        payload in vec(any::<u8>(), 0..64),
        rest in vec(any::<u8>(), 0..32),
    ) {
        let mut bytes = b"G4SC\x01\0\0\0".to_vec();
        bytes.extend_from_slice(&count.to_le_bytes());
        bytes.extend_from_slice(&code.to_le_bytes());
        bytes.extend_from_slice(&(payload.len() as u32).to_le_bytes());
        bytes.extend_from_slice(&payload);
        bytes.extend_from_slice(&rest);

        let _ = decode_commands(&bytes);
    }

    #[test]
    fn random_bytes_never_make_the_decoder_panic(bytes in vec(any::<u8>(), 0..64)) {
        prop_assert!(decode_commands(&bytes).is_err());
    }
}

#[test]
fn the_number_types_accept_only_the_numbers_of_their_range() {
    for value in [f32::NAN, f32::INFINITY, f32::NEG_INFINITY] {
        assert_eq!(Pixels::new(value), None);
        assert_eq!(Rems::new(value), None);
        assert_eq!(Fraction::new(value), None);
        assert_eq!(FlexFactor::new(value), None);
        assert_eq!(Opacity::new(value), None);
        assert_eq!(Lines::new(value), None);
    }
    assert_eq!(Opacity::new(-0.1), None);
    assert_eq!(Opacity::new(1.1), None);
    assert_eq!(Opacity::new(0.0).map(Opacity::value), Some(0.0));
    assert_eq!(Opacity::new(1.0).map(Opacity::value), Some(1.0));
    assert_eq!(Lines::new(-3.0).map(Lines::value), Some(-3.0));
    assert_eq!(FlexFactor::new(-1.0), None);
    assert_eq!(FlexFactor::new(1.5).map(FlexFactor::value), Some(1.5));
    assert_eq!(Pixels::new(-1.0).map(Pixels::value), Some(-1.0));
    assert_eq!(ChildIndex::new(ChildIndex::MAX + 1), None);
    assert_eq!(ClickCount::new(2).map(ClickCount::value), Some(2));
}

#[test]
fn listeners_contain_the_events_that_were_given() {
    for &event in EventKind::ALL {
        let only = Listeners::new(&[event]);
        for &other in EventKind::ALL {
            assert_eq!(only.contains(other), other == event, "{event:?} {other:?}");
        }
        assert!(Listeners::new(EventKind::ALL).contains(event));
        assert!(!Listeners::default().contains(event));
    }
}

#[test]
fn an_error_says_what_is_wrong_and_where() {
    let error = ProtocolError::UnknownCode {
        kind: CodeKind::NodeKind,
        code: 9,
        position: 26,
    };

    assert_eq!(
        error.to_string(),
        "NodeKind has the unknown code 9 at byte 26"
    );
}
