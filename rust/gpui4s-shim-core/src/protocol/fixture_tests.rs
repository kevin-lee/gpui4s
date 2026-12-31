//! Compares the codecs of this crate with the files in `protocol-fixtures/`.
//!
//! `FixtureSpec` in `gpui4s-protocol` compares the Scala codecs with the same files. Each side has
//! its own list of the expected values. So when one codec or one list changes and the other does
//! not, a test fails.
//!
//! `GPUI4S_WRITE_FIXTURES=1 cargo test -p gpui4s-shim-core fixture` writes the files. It deletes no
//! file. A normal run never writes.

use std::collections::BTreeSet;
use std::fs;
use std::path::PathBuf;

use super::test_codec::{decode_events, encode_commands};
use super::*;

const WRITE_VARIABLE: &str = "GPUI4S_WRITE_FIXTURES";

fn directory(category: &str) -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../protocol-fixtures")
        .join(category)
}

/// 16 bytes in each line, so that a change of a few bytes changes a few lines.
fn to_hex(bytes: &[u8]) -> String {
    bytes
        .chunks(16)
        .map(|line| {
            let line: Vec<String> = line.iter().map(|byte| format!("{byte:02x}")).collect();
            line.join(" ") + "\n"
        })
        .collect()
}

/// Checks that the files of the category are exactly the files of the cases, with the same bytes.
fn check_files(category: &str, cases: &[(&str, Vec<u8>)]) {
    let directory = directory(category);
    if std::env::var(WRITE_VARIABLE).is_ok_and(|value| value == "1") {
        fs::create_dir_all(&directory).expect("the fixture folder must be writable");
        for (name, bytes) in cases {
            fs::write(directory.join(format!("{name}.hex")), to_hex(bytes))
                .expect("the fixture file must be writable");
        }
    }

    let expected: BTreeSet<String> = cases
        .iter()
        .map(|(name, _)| format!("{name}.hex"))
        .collect();
    assert_eq!(expected.len(), cases.len(), "each case must have its name");
    let found: BTreeSet<String> = fs::read_dir(&directory)
        .unwrap_or_else(|error| panic!("{}: {error}", directory.display()))
        .map(|entry| entry.expect("the entry must be readable").file_name())
        .map(|name| name.to_string_lossy().into_owned())
        .collect();
    let old: Vec<_> = found.difference(&expected).collect();
    let missing: Vec<_> = expected.difference(&found).collect();
    assert!(
        old.is_empty() && missing.is_empty(),
        "{category}: files with no case: {old:?}, cases with no file: {missing:?}"
    );

    for (name, bytes) in cases {
        let content = fs::read_to_string(directory.join(format!("{name}.hex")))
            .expect("the fixture file must be readable");
        assert_eq!(
            content,
            to_hex(bytes),
            "{category}/{name}.hex must have the bytes of the encoder"
        );
    }
}

fn node(id: u64) -> NodeId {
    NodeId(id)
}

fn window(id: u64) -> WindowId {
    WindowId(id)
}

fn pixels(value: f32) -> Pixels {
    Pixels::new(value).expect("valid pixels")
}

fn opacity(value: f32) -> Opacity {
    Opacity::new(value).expect("a valid opacity")
}

fn millis(value: u32) -> Millis {
    Millis::new(value).expect("a valid time")
}

fn index(value: u32) -> ChildIndex {
    ChildIndex::new(value).expect("a valid index")
}

fn row(value: u32) -> RowIndex {
    RowIndex::new(value).expect("a valid index")
}

fn rows(value: u32) -> RowCount {
    RowCount::new(value).expect("a valid count")
}

fn abs_px(value: f32) -> AbsoluteLength {
    AbsoluteLength::InPixels(pixels(value))
}

fn abs_rem(value: f32) -> AbsoluteLength {
    AbsoluteLength::InRems(Rems::new(value).expect("valid rems"))
}

fn def_px(value: f32) -> DefiniteLength {
    DefiniteLength::Absolute(abs_px(value))
}

fn def_rem(value: f32) -> DefiniteLength {
    DefiniteLength::Absolute(abs_rem(value))
}

fn relative(value: f32) -> DefiniteLength {
    DefiniteLength::Relative(Fraction::new(value).expect("a valid fraction"))
}

fn factor(value: f32) -> FlexFactor {
    FlexFactor::new(value).expect("a valid factor")
}

fn color(red: u8, green: u8, blue: u8, alpha: u8) -> Color {
    Color {
        red,
        green,
        blue,
        alpha,
    }
}

fn set_style(properties: Vec<StyleProperty>) -> Vec<Command> {
    vec![Command::SetStyle {
        id: node(1),
        state: StyleState::Base,
        properties,
    }]
}

fn command_cases() -> Vec<(&'static str, Vec<Command>)> {
    use StyleProperty as P;

    vec![
        ("empty-batch", vec![]),
        (
            "create-node",
            vec![
                Command::CreateNode {
                    id: node(1),
                    kind: NodeKind::Div,
                },
                Command::CreateNode {
                    id: node(2),
                    kind: NodeKind::Text,
                },
                Command::CreateNode {
                    id: node(3),
                    kind: NodeKind::Img,
                },
                Command::CreateNode {
                    id: node(4),
                    kind: NodeKind::Svg,
                },
                Command::CreateNode {
                    id: node(5),
                    kind: NodeKind::TextField,
                },
                Command::CreateNode {
                    id: node(6),
                    kind: NodeKind::VirtualList,
                },
                Command::CreateNode {
                    id: node(7),
                    kind: NodeKind::Canvas,
                },
            ],
        ),
        ("remove-node", vec![Command::RemoveNode { id: node(3) }]),
        (
            "insert-child",
            vec![Command::InsertChild {
                parent: node(1),
                index: index(5),
                child: node(2),
            }],
        ),
        (
            "move-child",
            vec![Command::MoveChild {
                parent: node(1),
                from: index(2),
                to: index(0),
            }],
        ),
        (
            "remove-child",
            vec![Command::RemoveChild {
                parent: node(1),
                child: node(2),
            }],
        ),
        (
            "set-text",
            ["Hello, gpui4s", "", "é 한글 😀 \0 end"]
                .map(|text| Command::SetText {
                    id: node(2),
                    text: text.to_owned(),
                })
                .to_vec(),
        ),
        ("set-style-empty", set_style(vec![])),
        (
            "set-style-layout",
            set_style(vec![
                P::Display(Display::Block),
                P::Display(Display::Flex),
                P::Display(Display::None),
                P::FlexDirection(FlexDirection::Row),
                P::FlexDirection(FlexDirection::Column),
                P::FlexDirection(FlexDirection::RowReverse),
                P::FlexDirection(FlexDirection::ColumnReverse),
                P::FlexWrap(FlexWrap::NoWrap),
                P::FlexWrap(FlexWrap::Wrap),
                P::FlexWrap(FlexWrap::WrapReverse),
                P::FlexGrow(factor(1.0)),
                P::FlexShrink(factor(0.5)),
                P::FlexBasis(Length::Auto),
            ]),
        ),
        (
            "set-style-alignment",
            set_style(vec![
                P::AlignItems(AlignItems::Start),
                P::AlignItems(AlignItems::End),
                P::AlignItems(AlignItems::FlexStart),
                P::AlignItems(AlignItems::FlexEnd),
                P::AlignItems(AlignItems::Center),
                P::AlignItems(AlignItems::Baseline),
                P::AlignItems(AlignItems::Stretch),
                P::AlignSelf(AlignItems::Center),
                P::AlignContent(AlignContent::Start),
                P::AlignContent(AlignContent::End),
                P::AlignContent(AlignContent::FlexStart),
                P::AlignContent(AlignContent::FlexEnd),
                P::AlignContent(AlignContent::Center),
                P::AlignContent(AlignContent::Stretch),
                P::AlignContent(AlignContent::SpaceBetween),
                P::AlignContent(AlignContent::SpaceEvenly),
                P::AlignContent(AlignContent::SpaceAround),
                P::JustifyContent(AlignContent::SpaceBetween),
            ]),
        ),
        (
            "set-style-size",
            set_style(vec![
                P::Width(Length::Definite(def_px(100.5))),
                P::Height(Length::Definite(def_rem(2.0))),
                P::MinWidth(Length::Definite(relative(0.5))),
                P::MinHeight(Length::Auto),
                P::MaxWidth(Length::Definite(def_px(640.0))),
                P::MaxHeight(Length::Definite(relative(1.0))),
            ]),
        ),
        (
            "set-style-spacing",
            set_style(vec![
                P::PaddingTop(def_px(1.0)),
                P::PaddingRight(def_rem(2.0)),
                P::PaddingBottom(relative(0.25)),
                P::PaddingLeft(def_px(4.0)),
                P::MarginTop(Length::Definite(def_px(-5.0))),
                P::MarginRight(Length::Auto),
                P::MarginBottom(Length::Definite(def_rem(7.0))),
                P::MarginLeft(Length::Definite(relative(0.125))),
                P::ColumnGap(def_px(9.0)),
                P::RowGap(def_px(10.0)),
            ]),
        ),
        (
            "set-style-borders",
            set_style(vec![
                P::BorderTopWidth(abs_px(1.0)),
                P::BorderRightWidth(abs_px(2.0)),
                P::BorderBottomWidth(abs_px(3.0)),
                P::BorderLeftWidth(abs_rem(0.25)),
                P::TopLeftRadius(abs_px(5.0)),
                P::TopRightRadius(abs_px(6.0)),
                P::BottomRightRadius(abs_px(7.0)),
                P::BottomLeftRadius(abs_rem(0.5)),
            ]),
        ),
        (
            "set-style-colors-and-text",
            set_style(vec![
                P::Background(color(0x25, 0x63, 0xeb, 0xff)),
                P::BorderColor(color(0, 1, 2, 3)),
                P::TextColor(color(255, 254, 253, 0)),
                P::TextSize(abs_rem(1.5)),
            ]),
        ),
        (
            "set-style-effects",
            set_style(
                [0.0, 0.5, 1.0]
                    .map(|value| P::Opacity(Opacity::new(value).expect("a valid opacity")))
                    .into_iter()
                    .chain(CursorStyle::ALL.iter().copied().map(P::Cursor))
                    .chain(Overflow::ALL.iter().copied().map(P::OverflowX))
                    .chain([P::OverflowY(Overflow::Scroll)])
                    .collect(),
            ),
        ),
        (
            "set-style-states",
            StyleState::ALL[1..]
                .iter()
                .copied()
                .flat_map(|state| {
                    [
                        Command::SetStyle {
                            id: node(1),
                            state,
                            properties: vec![P::Background(color(1, 2, 3, 4))],
                        },
                        Command::ClearStyle {
                            id: node(1),
                            state,
                            properties: vec![StylePropertyName::Background],
                        },
                    ]
                })
                .collect(),
        ),
        (
            "set-style-number-limits",
            set_style(vec![
                P::Width(Length::Definite(def_px(-0.0))),
                P::Width(Length::Definite(def_px(0.1))),
                P::Width(Length::Definite(def_px(f32::MAX))),
                P::Width(Length::Definite(def_px(f32::MIN))),
                P::Width(Length::Definite(def_px(f32::from_bits(1)))),
                P::FlexGrow(factor(f32::MAX)),
                P::FlexGrow(factor(-0.0)),
            ]),
        ),
        (
            "clear-style",
            vec![Command::ClearStyle {
                id: node(1),
                state: StyleState::Base,
                properties: StylePropertyName::ALL.to_vec(),
            }],
        ),
        (
            "set-listeners",
            EventKind::ALL
                .iter()
                .map(std::slice::from_ref)
                .chain([EventKind::ALL, &[]])
                .map(|events| Command::SetListeners {
                    id: node(1),
                    events: Listeners::new(events),
                })
                .collect(),
        ),
        (
            "set-focusability",
            [
                Focusability::NotFocusable,
                Focusability::Focusable,
                Focusability::TabStop { index: 0 },
                Focusability::TabStop { index: -1 },
                Focusability::TabStop { index: i32::MAX },
                Focusability::TabStop { index: i32::MIN },
            ]
            .map(|focusability| Command::SetFocusability {
                id: node(1),
                focusability,
            })
            .to_vec(),
        ),
        ("focus-node", vec![Command::FocusNode { id: node(1) }]),
        (
            "set-image",
            vec![Command::SetImage {
                id: node(3),
                image: ImageId(9),
            }],
        ),
        (
            "set-image-style",
            ObjectFit::ALL
                .iter()
                .flat_map(|&object_fit| {
                    ImageColors::ALL
                        .iter()
                        .map(move |&colors| ImageStyle { object_fit, colors })
                })
                .map(|style| Command::SetImageStyle { id: node(3), style })
                .collect(),
        ),
        (
            "add-image",
            ImageFormat::ALL
                .iter()
                .map(|&format| ImageSource::Bytes {
                    format,
                    bytes: [0, 0x7f, 0x80, 0xff, format.code()].into(),
                })
                .chain([
                    ImageSource::Bytes {
                        format: ImageFormat::Png,
                        bytes: [].into(),
                    },
                    ImageSource::Uri {
                        uri: "https://example.com/그림.png".into(),
                    },
                    ImageSource::Uri { uri: "".into() },
                ])
                .map(|source| Command::AddImage {
                    id: ImageId(9),
                    source,
                })
                .collect(),
        ),
        (
            "remove-image",
            vec![Command::RemoveImage {
                id: ImageId(u64::MAX),
            }],
        ),
        (
            "set-field-text",
            TextUpdate::ALL
                .iter()
                .map(|&update| (update, 0, "한글 😀"))
                .chain([(TextUpdate::Correct, u64::MAX, "")])
                .map(|(update, revision, text)| Command::SetFieldText {
                    id: node(8),
                    revision: TextRevision(revision),
                    update,
                    text: text.to_owned(),
                })
                .collect(),
        ),
        (
            "set-placeholder",
            vec![Command::SetPlaceholder {
                id: node(8),
                text: "이름".to_owned(),
            }],
        ),
        (
            "set-rows",
            vec![
                Command::SetRows {
                    id: node(9),
                    count: rows(100_000),
                    height: abs_px(32.0),
                    indexes: vec![row(0), row(7), row(99_999)],
                },
                Command::SetRows {
                    id: node(9),
                    count: rows(0),
                    height: abs_rem(1.5),
                    indexes: Vec::new(),
                },
            ],
        ),
        (
            "set-actions",
            vec![
                Command::SetActions {
                    id: node(1),
                    actions: vec!["save".to_owned(), "검색".to_owned()],
                },
                Command::SetActions {
                    id: node(1),
                    actions: Vec::new(),
                },
            ],
        ),
        (
            "set-layer",
            Side::ALL
                .iter()
                .zip(Alignment::ALL.iter().cycle())
                .map(|(&side, &alignment)| Layer::Popup {
                    placement: Placement::Beside {
                        side,
                        alignment,
                        gap: pixels(4.5),
                    },
                })
                .chain([
                    Layer::Menu {
                        placement: Placement::At {
                            position: Position {
                                x: pixels(120.0),
                                y: pixels(-1.0),
                            },
                        },
                    },
                    Layer::Tooltip,
                    Layer::InLayout,
                ])
                .map(|layer| Command::SetLayer { id: node(1), layer })
                .collect(),
        ),
        (
            "set-transition",
            Easing::ALL
                .iter()
                .map(|&easing| {
                    Some(Transition {
                        duration: millis(200),
                        easing,
                    })
                })
                .chain([None])
                .map(|transition| Command::SetTransition {
                    id: node(1),
                    transition,
                })
                .collect(),
        ),
        (
            "set-animation",
            Repeat::ALL
                .iter()
                .map(|&repeat| {
                    Some(Animation {
                        from: vec![StyleProperty::Opacity(opacity(0.0))],
                        to: vec![
                            StyleProperty::Opacity(opacity(1.0)),
                            StyleProperty::Width(Length::Auto),
                        ],
                        duration: millis(Millis::MAX),
                        easing: Easing::EaseOut,
                        repeat,
                    })
                })
                .chain([None])
                .map(|animation| Command::SetAnimation {
                    id: node(1),
                    animation,
                })
                .collect(),
        ),
        (
            "set-drag-drop",
            vec![
                Command::SetDragDrop {
                    id: node(1),
                    drag: Some("card".to_owned()),
                    drops: vec!["card".to_owned(), "파일".to_owned()],
                },
                Command::SetDragDrop {
                    id: node(1),
                    drag: None,
                    drops: Vec::new(),
                },
            ],
        ),
        (
            "set-drawing",
            vec![
                Command::SetDrawing {
                    id: node(7),
                    paints: drawing(),
                },
                Command::SetDrawing {
                    id: node(7),
                    paints: Vec::new(),
                },
            ],
        ),
        (
            "set-key-bindings",
            vec![
                Command::SetKeyBindings {
                    bindings: vec![
                        binding("s", Modifiers::default(), true, "save"),
                        binding("up", all_modifiers(), false, "검색"),
                    ],
                },
                Command::SetKeyBindings {
                    bindings: Vec::new(),
                },
            ],
        ),
        (
            "set-menus",
            vec![
                Command::SetMenus { menus: menus() },
                Command::SetMenus { menus: Vec::new() },
            ],
        ),
        (
            "choose-paths",
            vec![
                Command::ChoosePaths {
                    request: RequestId(1),
                    kind: PathKind::Files,
                    options: OpenOptions {
                        count: PathCount::Many,
                        button_label: Some("가져오기".to_owned()),
                    },
                },
                Command::ChoosePaths {
                    request: RequestId(u64::MAX),
                    kind: PathKind::Folders,
                    options: OpenOptions {
                        count: PathCount::One,
                        button_label: None,
                    },
                },
            ],
        ),
        (
            "choose-save-path",
            vec![
                Command::ChooseSavePath {
                    request: RequestId(2),
                    options: SaveOptions {
                        folder: Some("/tmp/새 폴더".to_owned()),
                        name: Some("한글 파일.txt".to_owned()),
                    },
                },
                Command::ChooseSavePath {
                    request: RequestId(3),
                    options: SaveOptions {
                        folder: None,
                        name: None,
                    },
                },
            ],
        ),
        (
            "write-clipboard",
            vec![Command::WriteClipboard {
                text: "é\n한글".to_owned(),
            }],
        ),
        (
            "read-clipboard",
            vec![Command::ReadClipboard {
                request: RequestId(u64::MAX),
            }],
        ),
        (
            "open-window",
            vec![Command::OpenWindow {
                id: window(1),
                role: WindowRole::Main,
                options: WindowOptions {
                    title: "Counter 카운터".to_owned(),
                    width: pixels(480.0),
                    height: pixels(320.0),
                    minimum: None,
                },
                root_node: node(7),
            }],
        ),
        (
            "open-extra-window",
            vec![Command::OpenWindow {
                id: window(2),
                role: WindowRole::Extra,
                options: WindowOptions {
                    title: "메모".to_owned(),
                    width: pixels(480.0),
                    height: pixels(320.0),
                    minimum: Some(WindowSize {
                        width: pixels(200.0),
                        height: pixels(100.5),
                    }),
                },
                root_node: node(8),
            }],
        ),
        (
            "bring-window-to-front",
            vec![Command::BringWindowToFront { id: window(2) }],
        ),
        ("close-window", vec![Command::CloseWindow { id: window(1) }]),
        (
            "set-window-title",
            vec![Command::SetWindowTitle {
                id: window(1),
                title: "New title".to_owned(),
            }],
        ),
        ("quit", vec![Command::Quit]),
        (
            "set-close-question",
            vec![
                Command::SetCloseQuestion {
                    question: CloseQuestion {
                        message: "Work is still in progress".to_owned(),
                        detail: "저장 중".to_owned(),
                        wait_label: "Wait".to_owned(),
                        quit_label: "Quit Now".to_owned(),
                    },
                },
                Command::SetCloseQuestion {
                    question: CloseQuestion {
                        message: String::new(),
                        detail: String::new(),
                        wait_label: String::new(),
                        quit_label: String::new(),
                    },
                },
            ],
        ),
        ("clear-close-question", vec![Command::ClearCloseQuestion]),
        ("ask-before-quit", vec![Command::AskBeforeQuit]),
        (
            "id-and-index-limits",
            vec![
                Command::RemoveNode { id: node(0) },
                Command::RemoveNode { id: node(u64::MAX) },
                Command::RemoveNode {
                    id: node(i64::MAX as u64),
                },
                Command::RemoveNode {
                    id: node(i64::MIN as u64),
                },
                Command::RemoveNode {
                    id: node(0x0102_0304_0506_0708),
                },
                Command::MoveChild {
                    parent: node(1),
                    from: index(0),
                    to: index(ChildIndex::MAX),
                },
            ],
        ),
        (
            "several-messages",
            vec![
                Command::CreateNode {
                    id: node(1),
                    kind: NodeKind::Div,
                },
                Command::SetStyle {
                    id: node(1),
                    state: StyleState::Base,
                    properties: vec![P::Display(Display::Flex)],
                },
                Command::CreateNode {
                    id: node(2),
                    kind: NodeKind::Text,
                },
                Command::SetText {
                    id: node(2),
                    text: "0".to_owned(),
                },
                Command::InsertChild {
                    parent: node(1),
                    index: index(0),
                    child: node(2),
                },
                Command::Quit,
            ],
        ),
    ]
}

/// A file with a path, one of a browser, and a folder.
fn picked_files() -> Vec<PickedFile> {
    let file = |place, size, kind| PickedFile {
        place,
        size: FileSize::new(size).unwrap(),
        kind,
    };
    let path = |path: &str| FilePlace::Path {
        path: path.to_owned(),
    };
    let browser = FilePlace::Browser {
        id: FileId(7),
        name: "한글 파일 1.txt".to_owned(),
    };
    vec![
        file(path("/tmp/한글 파일.txt"), 10, FileKind::File),
        file(browser, FileSize::MAX, FileKind::File),
        file(path("/tmp/b"), 0, FileKind::Folder),
    ]
}

fn event_cases() -> Vec<(&'static str, Vec<Event>)> {
    let click = |source, x, y, modifiers, count| Event::Click {
        node: node(1),
        source,
        position: Position {
            x: pixels(x),
            y: pixels(y),
        },
        modifiers,
        count: ClickCount::new(count).expect("a valid count"),
    };
    let none = Modifiers::default();
    let at = |x, y| Position {
        x: pixels(x),
        y: pixels(y),
    };
    let count = |count| ClickCount::new(count).expect("a valid count");
    let lines = |value| Lines::new(value).expect("valid lines");
    let shift = Modifiers {
        shift: true,
        ..none
    };
    let keystroke = |key: &str, key_char: Option<&str>, modifiers| Keystroke {
        key: key.to_owned(),
        key_char: key_char.map(str::to_owned),
        modifiers,
    };

    vec![
        ("empty-batch", vec![]),
        (
            "click-sources",
            vec![
                click(ClickSource::Mouse, 160.0, 100.5, none, 1),
                click(ClickSource::Keyboard, 0.0, -0.0, none, 1),
                click(ClickSource::Touch, -1.5, 2.25, none, ClickCount::MAX),
            ],
        ),
        (
            "click-modifiers",
            [
                Modifiers {
                    control: true,
                    ..none
                },
                Modifiers { alt: true, ..none },
                Modifiers {
                    shift: true,
                    ..none
                },
                Modifiers {
                    platform: true,
                    ..none
                },
                Modifiers {
                    function: true,
                    ..none
                },
                Modifiers {
                    control: true,
                    alt: true,
                    shift: true,
                    platform: true,
                    function: true,
                },
            ]
            .map(|modifiers| click(ClickSource::Mouse, 1.0, 2.0, modifiers, 2))
            .to_vec(),
        ),
        (
            "mouse-down",
            MouseButton::ALL
                .iter()
                .map(|&button| Event::MouseDown {
                    node: node(1),
                    button,
                    position: at(1.5, -2.0),
                    modifiers: shift,
                    count: count(2),
                })
                .collect(),
        ),
        (
            "mouse-up",
            MouseButton::ALL
                .iter()
                .map(|&button| Event::MouseUp {
                    node: node(2),
                    button,
                    position: at(3.0, 4.0),
                    modifiers: none,
                    count: count(1),
                })
                .collect(),
        ),
        (
            "mouse-move",
            std::iter::once(None)
                .chain(MouseButton::ALL.iter().copied().map(Some))
                .map(|pressed| Event::MouseMove {
                    node: node(1),
                    position: at(5.0, 6.0),
                    pressed,
                    modifiers: shift,
                })
                .collect(),
        ),
        (
            "hover",
            HoverEvent::ALL
                .iter()
                .map(|&event| Event::Hover {
                    node: node(1),
                    event,
                })
                .collect(),
        ),
        (
            "scroll",
            vec![
                Event::Scroll {
                    node: node(1),
                    position: at(7.0, 8.0),
                    delta: ScrollDelta::InPixels {
                        x: pixels(0.5),
                        y: pixels(-20.0),
                    },
                    modifiers: shift,
                },
                Event::Scroll {
                    node: node(1),
                    position: at(7.0, 8.0),
                    delta: ScrollDelta::InLines {
                        x: lines(0.0),
                        y: lines(-3.0),
                    },
                    modifiers: none,
                },
            ],
        ),
        (
            "key-down",
            vec![
                Event::KeyDown {
                    node: node(1),
                    keystroke: keystroke("a", Some("A"), shift),
                    press: KeyPress::New,
                },
                Event::KeyDown {
                    node: node(1),
                    keystroke: keystroke("ㅎ", Some("한"), none),
                    press: KeyPress::Held,
                },
                Event::KeyDown {
                    node: node(1),
                    keystroke: keystroke("enter", None, none),
                    press: KeyPress::New,
                },
                Event::KeyDown {
                    node: node(1),
                    keystroke: keystroke("", Some(""), none),
                    press: KeyPress::New,
                },
            ],
        ),
        (
            "key-up",
            vec![
                Event::KeyUp {
                    node: node(2),
                    keystroke: keystroke("a", Some("A"), shift),
                },
                Event::KeyUp {
                    node: node(2),
                    keystroke: keystroke("up", None, none),
                },
            ],
        ),
        ("focus", vec![Event::Focus { node: node(1) }]),
        ("blur", vec![Event::Blur { node: node(1) }]),
        (
            "text-changed",
            vec![
                Event::TextChanged {
                    node: node(8),
                    revision: TextRevision(1),
                    text: "하".to_owned(),
                },
                Event::TextChanged {
                    node: node(8),
                    revision: TextRevision(u64::MAX),
                    text: String::new(),
                },
            ],
        ),
        (
            "rows-needed",
            vec![
                Event::RowsNeeded {
                    node: node(9),
                    first: row(40),
                    count: rows(25),
                    keep: vec![node(12), node(u64::MAX)],
                },
                Event::RowsNeeded {
                    node: node(9),
                    first: row(0),
                    count: rows(RowCount::MAX),
                    keep: Vec::new(),
                },
            ],
        ),
        (
            "action-called",
            vec![Event::ActionCalled {
                node: node(1),
                action: "검색".to_owned(),
            }],
        ),
        ("dismissed", vec![Event::Dismissed { node: node(1) }]),
        (
            "dropped",
            vec![Event::Dropped {
                target: node(1),
                source: node(u64::MAX),
                position: Position {
                    x: pixels(1.0),
                    y: pixels(2.0),
                },
                origin: Position {
                    x: pixels(-3.0),
                    y: pixels(4.5),
                },
                width: pixels(5.0),
                height: pixels(6.0),
                modifiers: Modifiers {
                    alt: true,
                    ..Modifiers::default()
                },
            }],
        ),
        (
            "files-dropped",
            vec![
                Event::FilesDropped {
                    target: node(1),
                    files: picked_files(),
                    position: at(1.0, 2.0),
                    origin: at(-3.0, 4.5),
                    width: pixels(5.0),
                    height: pixels(6.0),
                    modifiers: shift,
                },
                Event::FilesDropped {
                    target: node(u64::MAX),
                    files: Vec::new(),
                    position: at(0.0, 0.0),
                    origin: at(0.0, 0.0),
                    width: pixels(0.0),
                    height: pixels(0.0),
                    modifiers: none,
                },
            ],
        ),
        (
            "canvas-resized",
            vec![Event::CanvasResized {
                node: node(1),
                width: pixels(320.5),
                height: pixels(0.0),
            }],
        ),
        (
            "clipboard-read",
            [
                ClipboardResult::NoText,
                ClipboardResult::Text {
                    text: "é\n한글".to_owned(),
                },
                ClipboardResult::Unavailable,
                ClipboardResult::Denied {
                    message: "not allowed".to_owned(),
                },
            ]
            .map(|result| Event::ClipboardRead {
                request: RequestId(1),
                result,
            })
            .to_vec(),
        ),
        (
            "paths-chosen",
            [
                PathsResult::Cancelled,
                PathsResult::Chosen {
                    items: vec!["/tmp/한글 파일.txt".to_owned(), "/tmp/b".to_owned()],
                },
                PathsResult::Unavailable,
                PathsResult::NotUnicode {
                    path: "/tmp/\u{fffd}.txt".to_owned(),
                },
                PathsResult::Failed {
                    message: "no dialog".to_owned(),
                },
                PathsResult::NotAllowed,
            ]
            .map(|result| Event::PathsChosen {
                request: RequestId(1),
                result,
            })
            .to_vec(),
        ),
        (
            "files-chosen",
            [
                FilesResult::Cancelled,
                FilesResult::Chosen {
                    items: picked_files(),
                },
                FilesResult::Unavailable,
                FilesResult::NotUnicode {
                    path: "/tmp/\u{fffd}.txt".to_owned(),
                },
                FilesResult::Failed {
                    message: "no dialog".to_owned(),
                },
                FilesResult::NotAllowed,
            ]
            .map(|result| Event::FilesChosen {
                request: RequestId(1),
                result,
            })
            .to_vec(),
        ),
        ("window-opened", vec![Event::WindowOpened { id: window(1) }]),
        (
            "window-closed",
            vec![Event::WindowClosed {
                id: window(u64::MAX),
            }],
        ),
        (
            "window-close-requested",
            vec![Event::WindowCloseRequested { id: window(2) }],
        ),
        (
            "window-not-opened",
            vec![Event::WindowNotOpened {
                id: window(2),
                message: "창이 없음".to_owned(),
            }],
        ),
        (
            "start-failed",
            vec![
                Event::StartFailed {
                    failure: StartFailure::WindowNotOpened {
                        id: window(1),
                        message: "no display".to_owned(),
                    },
                },
                Event::StartFailed {
                    failure: StartFailure::FontNotLoaded {
                        message: "not a font: 글꼴".to_owned(),
                    },
                },
            ],
        ),
        ("close-delayed", vec![Event::CloseDelayed]),
        (
            "image-failed",
            vec![Event::ImageFailed {
                id: ImageId(9),
                message: "not an image: 그림".to_owned(),
            }],
        ),
        (
            "several-messages",
            vec![
                Event::WindowOpened { id: window(1) },
                click(ClickSource::Mouse, 3.0, 4.0, none, 1),
                Event::WindowClosed { id: window(1) },
            ],
        ),
    ]
}

fn all_modifiers() -> Modifiers {
    Modifiers {
        control: true,
        alt: true,
        shift: true,
        platform: true,
        function: true,
    }
}

/// Each kind of item, each mark and each command.
fn menus() -> Vec<Menu> {
    let call = |label: &str, action: &str, mark| MenuItem::Call {
        label: label.to_owned(),
        action: action.to_owned(),
        mark,
    };
    vec![
        Menu {
            title: "App".to_owned(),
            items: (MenuCommand::ALL.iter())
                .map(|&command| MenuItem::Standard {
                    label: format!("{command:?}"),
                    command,
                })
                .collect(),
        },
        Menu {
            title: "파일".to_owned(),
            items: vec![
                call("열기", "open", MenuMark::Unchecked),
                MenuItem::Separator,
                call("Wrap", "wrap", MenuMark::Checked),
                MenuItem::Submenu {
                    menu: Menu {
                        title: "Recent".to_owned(),
                        items: vec![call("a", "a", MenuMark::Unchecked)],
                    },
                },
            ],
        },
        Menu {
            title: String::new(),
            items: Vec::new(),
        },
    ]
}

/// The payload of `SetMenus` with one menu that has `levels` menus inside each other. The last one has the
/// item `last`.
fn nested_menus(levels: usize, last: &[u8]) -> Vec<u8> {
    let mut payload = vec![1, 0, 0, 0];
    let menu = [0, 0, 0, 0, 1, 0, 0, 0];
    payload.extend(menu);
    for _ in 0..levels {
        payload.push(3);
        payload.extend(menu);
    }
    payload.extend(last);
    payload
}

fn binding(key: &str, modifiers: Modifiers, secondary: bool, action: &str) -> KeyBinding {
    KeyBinding {
        shortcut: Shortcut {
            key: key.to_owned(),
            modifiers,
            secondary,
        },
        action: action.to_owned(),
    }
}

const COMMANDS: &[u8; 4] = b"G4SC";
const EVENTS: &[u8; 4] = b"G4SE";
/// The bytes of the ID 1.
const ID: [u8; 8] = [1, 0, 0, 0, 0, 0, 0, 0];

fn raw(magic: &[u8; 4], version: u32, count: u32, rest: &[u8]) -> Vec<u8> {
    [
        magic.as_slice(),
        &version.to_le_bytes(),
        &count.to_le_bytes(),
        rest,
    ]
    .concat()
}

fn message(code: u16, payload: &[&[u8]]) -> Vec<u8> {
    let payload = payload.concat();
    let length = payload.len() as u32;
    [&code.to_le_bytes()[..], &length.to_le_bytes(), &payload].concat()
}

/// A batch with one message. Its payload starts at byte 18.
fn one(magic: &[u8; 4], code: u16, payload: &[&[u8]]) -> Vec<u8> {
    raw(magic, 1, 1, &message(code, payload))
}

/// A `SetStyle` with one property. The code of the property is at byte 31, its value at byte 32.
fn one_property(property: &[u8]) -> Vec<u8> {
    one(COMMANDS, 0x11, &[&ID, &[0], &[1, 0, 0, 0], property])
}

fn unit_and_number(property: u8, unit: u8, value: f32) -> Vec<u8> {
    let mut bytes = vec![property, unit];
    bytes.extend_from_slice(&value.to_le_bytes());
    bytes
}

/// Each kind of paint and each kind of step.
fn drawing() -> Vec<Paint> {
    let at = |x, y| Position {
        x: pixels(x),
        y: pixels(y),
    };
    let red = color(255, 0, 0, 255);
    vec![
        Paint::Rectangle {
            origin: at(1.0, 2.0),
            width: pixels(3.0),
            height: pixels(4.0),
            radius: pixels(0.5),
            background: Some(red),
            border: Some(Border {
                width: pixels(1.5),
                color: color(0, 0, 255, 128),
            }),
        },
        Paint::Rectangle {
            origin: at(-1.0, 0.0),
            width: pixels(0.0),
            height: pixels(0.0),
            radius: pixels(0.0),
            background: None,
            border: None,
        },
        Paint::Fill {
            path: vec![
                PathStep::MoveTo(at(1.0, 2.0)),
                PathStep::LineTo(at(3.0, 4.0)),
                PathStep::CurveTo {
                    end: at(5.0, 6.0),
                    control: at(7.0, 8.0),
                },
                PathStep::CubicTo {
                    end: at(9.0, 10.0),
                    first_control: at(11.0, 12.0),
                    second_control: at(13.0, 14.0),
                },
                PathStep::Close,
            ],
            color: red,
        },
        Paint::Stroke {
            path: (ArcSize::ALL.iter().zip(ArcDirection::ALL))
                .map(|(&size, &direction)| PathStep::ArcTo {
                    end: at(1.0, 2.0),
                    radius: pixels(3.0),
                    size,
                    direction,
                })
                .collect(),
            width: pixels(2.0),
            color: red,
        },
        Paint::Text {
            content: "3개".to_owned(),
            position: at(1.0, 2.0),
            align: TextAlign::Center,
            size: Some(abs_rem(1.5)),
            color: Some(red),
        },
        Paint::Text {
            content: String::new(),
            position: at(0.0, 0.0),
            align: TextAlign::Start,
            size: None,
            color: None,
        },
        Paint::Text {
            content: "end".to_owned(),
            position: at(0.0, 0.0),
            align: TextAlign::End,
            size: None,
            color: None,
        },
    ]
}

fn unknown_code(kind: CodeKind, code: u32, position: usize) -> ProtocolError {
    ProtocolError::UnknownCode {
        kind,
        code,
        position,
    }
}

fn out_of_range(kind: NumberKind, position: usize) -> ProtocolError {
    ProtocolError::NumberOutOfRange { kind, position }
}

fn too_large(length: u32, remaining: usize, position: usize) -> ProtocolError {
    ProtocolError::LengthTooLarge {
        length,
        remaining,
        position,
    }
}

fn cut_off(needed: usize, remaining: usize, position: usize) -> ProtocolError {
    ProtocolError::CutOff {
        needed,
        remaining,
        position,
    }
}

type BrokenCase = (&'static str, Vec<u8>, ProtocolError);

fn broken_command_cases() -> Vec<BrokenCase> {
    let quit = message(0x30, &[]);
    let max = u32::MAX.to_le_bytes();
    let nan = f32::from_bits(0x7fc0_0000);
    vec![
        ("no-bytes", vec![], cut_off(4, 0, 0)),
        (
            "magic-of-events",
            raw(EVENTS, 1, 0, &[]),
            ProtocolError::WrongMagic { found: 0x4553_3447 },
        ),
        (
            "wrong-version",
            raw(COMMANDS, 2, 0, &[]),
            ProtocolError::WrongVersion { found: 2 },
        ),
        (
            "cut-off-header",
            raw(COMMANDS, 1, 0, &[])[..10].to_vec(),
            cut_off(4, 2, 8),
        ),
        (
            "count-too-large",
            raw(COMMANDS, 1, u32::MAX, &quit),
            too_large(u32::MAX, 6, 8),
        ),
        (
            "missing-message",
            raw(COMMANDS, 1, 2, &message(0x02, &[&ID])),
            cut_off(2, 0, 26),
        ),
        (
            "bytes-after-last-message",
            raw(COMMANDS, 1, 1, &[&quit[..], &[0, 0]].concat()),
            ProtocolError::TrailingBytes {
                count: 2,
                position: 18,
            },
        ),
        (
            "payload-length-too-large",
            raw(COMMANDS, 1, 1, &[0x30, 0, 1, 0, 0, 0]),
            too_large(1, 0, 14),
        ),
        (
            "payload-too-short",
            one(COMMANDS, 0x02, &[&ID[..7]]),
            cut_off(8, 7, 18),
        ),
        (
            "payload-too-long",
            one(COMMANDS, 0x30, &[&[9]]),
            ProtocolError::TrailingBytes {
                count: 1,
                position: 18,
            },
        ),
        (
            "string-length-too-large",
            one(COMMANDS, 0x10, &[&ID, &max, b"a"]),
            too_large(u32::MAX, 1, 26),
        ),
        (
            "invalid-utf8",
            one(COMMANDS, 0x10, &[&ID, &[3, 0, 0, 0], &[0xed, 0xa0, 0x80]]),
            ProtocolError::InvalidUtf8 { position: 30 },
        ),
        (
            "cut-off-utf8",
            one(COMMANDS, 0x10, &[&ID, &[2, 0, 0, 0], &[0xe2, 0x82]]),
            ProtocolError::InvalidUtf8 { position: 30 },
        ),
        (
            "unknown-node-kind",
            one(COMMANDS, 0x01, &[&ID, &[7]]),
            unknown_code(CodeKind::NodeKind, 7, 26),
        ),
        (
            "unknown-style-state",
            one(COMMANDS, 0x11, &[&ID, &[7], &[0, 0, 0, 0]]),
            unknown_code(CodeKind::StyleState, 7, 26),
        ),
        (
            "style-count-too-large",
            one(COMMANDS, 0x11, &[&ID, &[0], &[2, 0, 0, 0], &[1, 0]]),
            too_large(2, 2, 27),
        ),
        (
            "unknown-style-property",
            one_property(&[43, 0]),
            unknown_code(CodeKind::StyleProperty, 43, 31),
        ),
        (
            "unknown-style-property-name",
            one(COMMANDS, 0x12, &[&ID, &[0], &[2, 0, 0, 0], &[1, 0]]),
            unknown_code(CodeKind::StyleProperty, 0, 32),
        ),
        (
            "unknown-display",
            one_property(&[1, 3]),
            unknown_code(CodeKind::Display, 3, 32),
        ),
        (
            "unknown-flex-direction",
            one_property(&[2, 4]),
            unknown_code(CodeKind::FlexDirection, 4, 32),
        ),
        (
            "unknown-flex-wrap",
            one_property(&[3, 3]),
            unknown_code(CodeKind::FlexWrap, 3, 32),
        ),
        (
            "unknown-align-items",
            one_property(&[7, 7]),
            unknown_code(CodeKind::AlignItems, 7, 32),
        ),
        (
            "unknown-align-content",
            one_property(&[9, 255]),
            unknown_code(CodeKind::AlignContent, 255, 32),
        ),
        (
            "unknown-cursor-style",
            one_property(&[40, 21]),
            unknown_code(CodeKind::CursorStyle, 21, 32),
        ),
        (
            "unknown-overflow",
            one_property(&[42, 4]),
            unknown_code(CodeKind::Overflow, 4, 32),
        ),
        (
            "opacity-too-large",
            one_property(&[&[39], &1.5_f32.to_le_bytes()[..]].concat()),
            out_of_range(NumberKind::Opacity, 32),
        ),
        (
            "unknown-length-unit",
            one_property(&[11, 4]),
            unknown_code(CodeKind::LengthUnit, 4, 32),
        ),
        (
            "auto-as-padding",
            one_property(&[17, 3]),
            unknown_code(CodeKind::LengthUnit, 3, 32),
        ),
        (
            "fraction-as-border-width",
            one_property(&unit_and_number(27, 2, 0.5)),
            unknown_code(CodeKind::LengthUnit, 2, 32),
        ),
        (
            "pixels-nan",
            one_property(&unit_and_number(11, 0, nan)),
            out_of_range(NumberKind::Pixels, 33),
        ),
        (
            "rems-infinity",
            one_property(&unit_and_number(11, 1, f32::INFINITY)),
            out_of_range(NumberKind::Rems, 33),
        ),
        (
            "fraction-negative-infinity",
            one_property(&unit_and_number(11, 2, f32::NEG_INFINITY)),
            out_of_range(NumberKind::Fraction, 33),
        ),
        (
            "flex-factor-negative",
            one_property(&[&[4], &(-1.0_f32).to_le_bytes()[..]].concat()),
            out_of_range(NumberKind::FlexFactor, 32),
        ),
        (
            "child-index-too-large",
            one(COMMANDS, 0x03, &[&ID, &0x8000_0000_u32.to_le_bytes(), &ID]),
            out_of_range(NumberKind::ChildIndex, 26),
        ),
        (
            "unknown-listener",
            one(COMMANDS, 0x13, &[&ID, &0x8000_0001_u32.to_le_bytes()]),
            unknown_code(CodeKind::Listeners, 0x8000_0000, 26),
        ),
        (
            "unknown-shortcut-modifier",
            one(
                COMMANDS,
                0x60,
                &[&[1, 0, 0, 0], &[1, 0, 0, 0], b"s", &[0x61], &[0, 0, 0, 0]],
            ),
            unknown_code(CodeKind::Modifiers, 0x40, 27),
        ),
        (
            "key-binding-count-too-large",
            one(COMMANDS, 0x60, &[&[2, 0, 0, 0], &[0; 17]]),
            too_large(2, 17, 18),
        ),
        (
            "unknown-focusability",
            one(COMMANDS, 0x14, &[&ID, &[3]]),
            unknown_code(CodeKind::Focusability, 3, 26),
        ),
        (
            "cut-off-tab-index",
            one(COMMANDS, 0x14, &[&ID, &[2, 0, 0]]),
            cut_off(4, 2, 27),
        ),
        (
            "unknown-object-fit",
            one(COMMANDS, 0x17, &[&ID, &[5, 0]]),
            unknown_code(CodeKind::ObjectFit, 5, 26),
        ),
        (
            "unknown-image-colors",
            one(COMMANDS, 0x17, &[&ID, &[0, 2]]),
            unknown_code(CodeKind::ImageColors, 2, 27),
        ),
        (
            "unknown-image-source",
            one(COMMANDS, 0x40, &[&ID, &[2]]),
            unknown_code(CodeKind::ImageSource, 2, 26),
        ),
        (
            "unknown-image-format",
            one(COMMANDS, 0x40, &[&ID, &[0, 9], &[0, 0, 0, 0]]),
            unknown_code(CodeKind::ImageFormat, 9, 27),
        ),
        (
            "unknown-text-update",
            one(COMMANDS, 0x18, &[&ID, &ID, &[2], &[0, 0, 0, 0]]),
            unknown_code(CodeKind::TextUpdate, 2, 34),
        ),
        (
            "row-count-too-large",
            one(COMMANDS, 0x1a, &[&ID, &[0, 0, 0, 0x80]]),
            out_of_range(NumberKind::RowCount, 26),
        ),
        (
            "row-index-too-large",
            one(
                COMMANDS,
                0x1a,
                &[
                    &ID,
                    &[1, 0, 0, 0],
                    &[0, 0, 0, 0, 0],
                    &[1, 0, 0, 0],
                    &[0, 0, 0, 0x80],
                ],
            ),
            out_of_range(NumberKind::RowIndex, 39),
        ),
        (
            "fraction-as-row-height",
            one(COMMANDS, 0x1a, &[&ID, &[1, 0, 0, 0], &[2, 0, 0, 0, 0]]),
            unknown_code(CodeKind::LengthUnit, 2, 30),
        ),
        (
            "unknown-layer",
            one(COMMANDS, 0x1c, &[&ID, &[4]]),
            unknown_code(CodeKind::Layer, 4, 26),
        ),
        (
            "unknown-placement",
            one(COMMANDS, 0x1c, &[&ID, &[1, 2]]),
            unknown_code(CodeKind::Placement, 2, 27),
        ),
        (
            "unknown-side",
            one(COMMANDS, 0x1c, &[&ID, &[2, 0, 4, 0], &[0; 4]]),
            unknown_code(CodeKind::Side, 4, 28),
        ),
        (
            "unknown-alignment",
            one(COMMANDS, 0x1c, &[&ID, &[1, 0, 0, 3], &[0; 4]]),
            unknown_code(CodeKind::Alignment, 3, 29),
        ),
        (
            "unknown-transition",
            one(COMMANDS, 0x1d, &[&ID, &[2]]),
            unknown_code(CodeKind::Presence, 2, 26),
        ),
        (
            "unknown-easing",
            one(COMMANDS, 0x1d, &[&ID, &[1, 0, 0, 0, 0, 4]]),
            unknown_code(CodeKind::Easing, 4, 31),
        ),
        (
            "millis-out-of-range",
            one(COMMANDS, 0x1d, &[&ID, &[1, 0, 0, 0, 0x80, 0]]),
            out_of_range(NumberKind::Millis, 27),
        ),
        (
            "unknown-animation",
            one(COMMANDS, 0x1e, &[&ID, &[2]]),
            unknown_code(CodeKind::Presence, 2, 26),
        ),
        (
            "unknown-repeat",
            one(COMMANDS, 0x1e, &[&ID, &[1], &[0; 8], &[0; 4], &[0, 3]]),
            unknown_code(CodeKind::Repeat, 3, 40),
        ),
        (
            "unknown-drag",
            one(COMMANDS, 0x1f, &[&ID, &[2]]),
            unknown_code(CodeKind::Presence, 2, 26),
        ),
        (
            "unknown-paint",
            one(COMMANDS, 0x70, &[&ID, &[1, 0, 0, 0], &[4], &[0; 8]]),
            unknown_code(CodeKind::Paint, 4, 30),
        ),
        (
            "paint-count-too-large",
            one(COMMANDS, 0x70, &[&ID, &[1, 0, 0, 0], &[1], &[0; 7]]),
            too_large(1, 8, 26),
        ),
        (
            "unknown-path-step",
            one(
                COMMANDS,
                0x70,
                &[&ID, &[1, 0, 0, 0], &[1], &[1, 0, 0, 0], &[6], &[0; 4]],
            ),
            unknown_code(CodeKind::PathStep, 6, 35),
        ),
        (
            "unknown-arc-size",
            one(
                COMMANDS,
                0x70,
                &[
                    &ID,
                    &[1, 0, 0, 0],
                    &[1],
                    &[1, 0, 0, 0],
                    &[4],
                    &[0; 12],
                    &[2, 0],
                    &[0; 4],
                ],
            ),
            unknown_code(CodeKind::ArcSize, 2, 48),
        ),
        (
            "unknown-arc-direction",
            one(
                COMMANDS,
                0x70,
                &[
                    &ID,
                    &[1, 0, 0, 0],
                    &[1],
                    &[1, 0, 0, 0],
                    &[4],
                    &[0; 12],
                    &[1, 2],
                    &[0; 4],
                ],
            ),
            unknown_code(CodeKind::ArcDirection, 2, 49),
        ),
        (
            "unknown-text-align",
            one(
                COMMANDS,
                0x70,
                &[&ID, &[1, 0, 0, 0], &[3], &[0; 4], &[0; 8], &[3, 0, 0]],
            ),
            unknown_code(CodeKind::TextAlign, 3, 43),
        ),
        (
            "unknown-window-role",
            one(COMMANDS, 0x20, &[&ID, &[2]]),
            unknown_code(CodeKind::WindowRole, 2, 26),
        ),
        (
            "unknown-path-kind",
            one(COMMANDS, 0x80, &[&ID, &[2, 0, 0]]),
            unknown_code(CodeKind::PathKind, 2, 26),
        ),
        (
            "unknown-path-count",
            one(COMMANDS, 0x80, &[&ID, &[0, 2, 0]]),
            unknown_code(CodeKind::PathCount, 2, 27),
        ),
        (
            "unknown-menu-item",
            one(COMMANDS, 0x61, &[&nested_menus(0, &[4])]),
            unknown_code(CodeKind::MenuItem, 4, 30),
        ),
        (
            "unknown-menu-mark",
            one(
                COMMANDS,
                0x61,
                &[&nested_menus(0, &[1, 0, 0, 0, 0, 0, 0, 0, 0, 2])],
            ),
            unknown_code(CodeKind::MenuMark, 2, 39),
        ),
        (
            "unknown-menu-command",
            one(COMMANDS, 0x61, &[&nested_menus(0, &[2, 0, 0, 0, 0, 13])]),
            unknown_code(CodeKind::MenuCommand, 13, 35),
        ),
        (
            "menu-count-too-large",
            one(COMMANDS, 0x61, &[&[2, 0, 0, 0], &[0; 15]]),
            too_large(2, 15, 18),
        ),
        (
            "too-many-menu-levels",
            one(COMMANDS, 0x61, &[&nested_menus(9, &[0])]),
            unknown_code(CodeKind::MenuItem, 3, 102),
        ),
        (
            "image-length-too-large",
            one(COMMANDS, 0x40, &[&ID, &[0, 0], &[3, 0, 0, 0], &[1, 2]]),
            too_large(3, 2, 28),
        ),
    ]
}

fn broken_event_cases() -> Vec<BrokenCase> {
    let one_px = 1.0_f32.to_le_bytes();
    let nan = 0x7fc0_0000_u32.to_le_bytes();
    let count = [1, 0, 0, 0];
    let click = |source: u8, x: [u8; 4], y: [u8; 4], modifiers: u8, count: [u8; 4]| {
        one(
            EVENTS,
            0x01,
            &[&ID, &[source], &x, &y, &[modifiers], &count],
        )
    };
    vec![
        (
            "magic-of-commands",
            raw(COMMANDS, 1, 0, &[]),
            ProtocolError::WrongMagic { found: 0x4353_3447 },
        ),
        (
            "wrong-version",
            raw(EVENTS, u32::MAX, 0, &[]),
            ProtocolError::WrongVersion { found: u32::MAX },
        ),
        (
            "unknown-click-source",
            click(3, one_px, one_px, 0, count),
            unknown_code(CodeKind::ClickSource, 3, 26),
        ),
        (
            "position-nan",
            click(0, one_px, nan, 0, count),
            out_of_range(NumberKind::Pixels, 31),
        ),
        (
            "unknown-modifier",
            click(0, one_px, one_px, 0b1010_0001, count),
            unknown_code(CodeKind::Modifiers, 0b1010_0000, 35),
        ),
        (
            "click-count-too-large",
            click(0, one_px, one_px, 0, [0xff; 4]),
            out_of_range(NumberKind::ClickCount, 36),
        ),
        (
            "unknown-mouse-button",
            one(EVENTS, 0x02, &[&ID, &[5], &one_px, &one_px, &[0], &count]),
            unknown_code(CodeKind::MouseButton, 5, 26),
        ),
        (
            "unknown-pressed-button",
            one(EVENTS, 0x04, &[&ID, &one_px, &one_px, &[5], &[0]]),
            unknown_code(CodeKind::MouseButton, 5, 34),
        ),
        (
            "unknown-hover-event",
            one(EVENTS, 0x05, &[&ID, &[2]]),
            unknown_code(CodeKind::HoverEvent, 2, 26),
        ),
        (
            "unknown-scroll-unit",
            one(
                EVENTS,
                0x06,
                &[&ID, &one_px, &one_px, &[2], &one_px, &one_px, &[0]],
            ),
            unknown_code(CodeKind::ScrollUnit, 2, 34),
        ),
        (
            "scroll-lines-nan",
            one(
                EVENTS,
                0x06,
                &[&ID, &one_px, &one_px, &[1], &one_px, &nan, &[0]],
            ),
            out_of_range(NumberKind::Lines, 39),
        ),
        (
            "unknown-key-press",
            one(EVENTS, 0x07, &[&ID, &[1, 0, 0, 0, b'a'], &[0], &[0], &[2]]),
            unknown_code(CodeKind::KeyPress, 2, 33),
        ),
        (
            "unknown-key-char",
            one(EVENTS, 0x08, &[&ID, &[1, 0, 0, 0, b'a'], &[2], &[0]]),
            unknown_code(CodeKind::KeyChar, 2, 31),
        ),
        (
            "unknown-clipboard-result",
            one(EVENTS, 0x50, &[&ID, &[4]]),
            unknown_code(CodeKind::ClipboardResult, 4, 26),
        ),
        (
            "unknown-paths-result",
            one(EVENTS, 0x60, &[&ID, &[6]]),
            unknown_code(CodeKind::PathsResult, 6, 26),
        ),
        (
            "unknown-files-result",
            one(EVENTS, 0x61, &[&ID, &[6]]),
            unknown_code(CodeKind::PathsResult, 6, 26),
        ),
        (
            "unknown-file-place",
            one(EVENTS, 0x61, &[&ID, &[1], &[1, 0, 0, 0], &[2], &[0; 13]]),
            unknown_code(CodeKind::FilePlace, 2, 31),
        ),
        (
            "file-size-too-large",
            one(
                EVENTS,
                0x61,
                &[&ID, &[1], &[1, 0, 0, 0], &[0; 5], &[0xff; 8], &[0]],
            ),
            out_of_range(NumberKind::FileSize, 36),
        ),
        (
            "unknown-file-kind",
            one(
                EVENTS,
                0x61,
                &[&ID, &[1], &[1, 0, 0, 0], &[0; 5], &[0; 8], &[2]],
            ),
            unknown_code(CodeKind::FileKind, 2, 44),
        ),
        (
            "too-many-files",
            one(EVENTS, 0x61, &[&ID, &[1], &[2, 0, 0, 0], &[0; 14]]),
            ProtocolError::LengthTooLarge {
                length: 2,
                remaining: 14,
                position: 27,
            },
        ),
        (
            "unknown-start-failure",
            one(EVENTS, 0x30, &[&[2]]),
            unknown_code(CodeKind::StartFailure, 2, 18),
        ),
        (
            "invalid-utf8",
            one(EVENTS, 0x30, &[&[1], &[1, 0, 0, 0], &[0xff]]),
            ProtocolError::InvalidUtf8 { position: 23 },
        ),
        (
            "payload-too-long",
            one(EVENTS, 0x20, &[&ID, &[0]]),
            ProtocolError::TrailingBytes {
                count: 1,
                position: 26,
            },
        ),
    ]
}

/// A known message between 2 messages that no decoder knows.
fn unknown_messages(magic: &[u8; 4], known: &[u8]) -> Vec<u8> {
    let messages = [
        message(0x7fff, &[&[1, 2, 3]]),
        known.to_vec(),
        message(0xffff, &[]),
    ];
    raw(magic, 1, 3, &messages.concat())
}

fn batch<A>(messages: Vec<A>, skipped: Vec<u16>) -> Batch<A> {
    Batch { messages, skipped }
}

#[test]
fn fixture_files_of_commands_agree() {
    let cases = command_cases();
    let files: Vec<_> = cases
        .iter()
        .map(|(name, commands)| (*name, encode_commands(commands)))
        .collect();

    check_files("commands", &files);

    for ((name, commands), (_, bytes)) in cases.into_iter().zip(files) {
        assert_eq!(
            decode_commands(&bytes),
            Ok(batch(commands, vec![])),
            "{name}"
        );
    }
}

#[test]
fn fixture_files_of_events_agree() {
    let cases = event_cases();
    let files: Vec<_> = cases
        .iter()
        .map(|(name, events)| (*name, encode_events(events)))
        .collect();

    check_files("events", &files);

    for ((name, events), (_, bytes)) in cases.into_iter().zip(files) {
        assert_eq!(decode_events(&bytes), Ok(batch(events, vec![])), "{name}");
    }
}

fn check_broken<A: PartialEq + std::fmt::Debug>(
    category: &str,
    cases: Vec<BrokenCase>,
    decode: fn(&[u8]) -> Result<Batch<A>, ProtocolError>,
) {
    let files: Vec<_> = cases
        .iter()
        .map(|(name, bytes, _)| (*name, bytes.clone()))
        .collect();

    check_files(category, &files);

    for (name, bytes, error) in cases {
        assert_eq!(decode(&bytes), Err(error), "{name}");
    }
}

#[test]
fn fixture_files_of_broken_commands_give_their_error() {
    check_broken("broken-commands", broken_command_cases(), decode_commands);
}

#[test]
fn fixture_files_of_broken_events_give_their_error() {
    check_broken("broken-events", broken_event_cases(), decode_events);
}

#[test]
fn fixture_files_with_unknown_messages_skip_them() {
    let commands = unknown_messages(COMMANDS, &message(0x30, &[]));
    let events = unknown_messages(EVENTS, &message(0x20, &[&ID]));

    check_files(
        "unknown-messages",
        &[("commands", commands.clone()), ("events", events.clone())],
    );

    let skipped = vec![0x7fff, 0xffff];
    assert_eq!(
        decode_commands(&commands),
        Ok(batch(vec![Command::Quit], skipped.clone()))
    );
    assert_eq!(
        decode_events(&events),
        Ok(batch(vec![Event::WindowOpened { id: window(1) }], skipped))
    );
}

#[test]
fn a_menu_can_have_8_levels_of_menus_inside_it() {
    let batch = one(COMMANDS, 0x61, &[&nested_menus(Menu::MAX_LEVELS, &[0])]);
    assert!(decode_commands(&batch).is_ok());
}
