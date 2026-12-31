//! Drag and drop in a test window: the copy at the mouse, the targets and the events.

use gpui::MouseButton;

use super::*;
use crate::protocol::{
    FileId, FileKind, FilePlace, FileSize, FlexFactor, Focusability, Modifiers, PickedFile,
    RowCount, RowIndex, TextRevision, TextUpdate,
};

const CARD: u64 = 10;
const LEFT: u64 = 20;
const RIGHT: u64 = 30;
const INNER: u64 = 31;

fn drag_drop(id: u64, drag: Option<&str>, drops: &[&str]) -> Command {
    Command::SetDragDrop {
        id: NodeId(id),
        drag: drag.map(str::to_owned),
        drops: drops.iter().map(|&kind| kind.to_owned()).collect(),
    }
}

fn wide(value: f32) -> StyleProperty {
    StyleProperty::Width(length(value))
}

fn high(value: f32) -> StyleProperty {
    StyleProperty::Height(length(value))
}

/// The window of 300 x 200 has a row with the columns LEFT and RIGHT of 100 x 200. LEFT has the card of 80 x 20
/// with the text "card". RIGHT has INNER of 100 x 50. LEFT and RIGHT accept a card.
fn board() -> Vec<Command> {
    vec![
        create(1, NodeKind::Div),
        style(1, vec![StyleProperty::Display(Display::Flex)]),
        create(LEFT, NodeKind::Div),
        style(LEFT, vec![wide(100.0), high(200.0)]),
        create(RIGHT, NodeKind::Div),
        style(RIGHT, vec![wide(100.0), high(200.0)]),
        create(INNER, NodeKind::Div),
        style(INNER, vec![high(50.0)]),
        create(CARD, NodeKind::Div),
        style(CARD, vec![wide(80.0), high(20.0)]),
        create(11, NodeKind::Text),
        text(11, "card"),
        insert(CARD, 0, 11),
        insert(LEFT, 0, CARD),
        insert(RIGHT, 0, INNER),
        insert(1, 0, LEFT),
        insert(1, 1, RIGHT),
        listen(CARD),
        drag_drop(CARD, Some("card"), &[]),
        drag_drop(LEFT, None, &["card"]),
        drag_drop(RIGHT, None, &["other", "card"]),
    ]
}

fn launch(more: Vec<Command>) -> (Scala, TestApp) {
    let mut config = board();
    config.extend(more);
    config.push(open(1, 1));
    let scala = Scala::new(&config, no_reaction);
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    (scala, app)
}

fn send(scala: &Scala, app: &TestApp, commands: &[Command]) {
    (scala.shim.apply(&encode_commands(commands))).expect("the commands are valid");
    app.update(|cx| scala.shim.after_callback(cx));
}

/// Presses the card at 10, 10 and moves the mouse with the button down.
fn drag_card_to(app: &TestApp, x: f32, y: f32) {
    app.button_down(10.0, 10.0, MouseButton::Left);
    app.move_with(15.0, 10.0, Some(MouseButton::Left));
    app.move_with(x, y, Some(MouseButton::Left));
}

fn drop_at(app: &TestApp, x: f32, y: f32) {
    drag_card_to(app, x, y);
    app.button_up(x, y, MouseButton::Left);
}

fn drops(scala: &Scala) -> Vec<(u64, u64)> {
    (scala.events().iter())
        .filter_map(|event| match event {
            Event::Dropped { target, source, .. } => Some((target.0, source.0)),
            _ => None,
        })
        .collect()
}

fn cards_shown(scala: &Scala) -> usize {
    let texts = scala.shim.drawn_texts();
    texts.iter().filter(|text| *text == "card").count()
}

#[test]
fn a_drop_sends_one_event_with_the_places_and_no_click() {
    let (scala, app) = launch(vec![]);
    drop_at(&app, 150.0, 100.0);
    let place = |x, y| Position {
        x: pixels(x),
        y: pixels(y),
    };
    assert_eq!(
        scala.events(),
        [Event::Dropped {
            target: NodeId(RIGHT),
            source: NodeId(CARD),
            position: place(150.0, 100.0),
            origin: place(100.0, 0.0),
            width: pixels(100.0),
            height: pixels(200.0),
            modifiers: Modifiers::default(),
        }]
    );
    // The drag is over.
    app.button_up(150.0, 100.0, MouseButton::Left);
    assert_eq!(scala.events().len(), 1);
    app.end();
}

#[test]
fn a_press_that_does_not_move_is_a_click() {
    let (scala, app) = launch(vec![]);
    app.button_down(10.0, 10.0, MouseButton::Left);
    app.move_with(11.0, 10.0, Some(MouseButton::Left));
    app.button_up(11.0, 10.0, MouseButton::Left);
    assert_eq!(scala.clicks(), [NodeId(CARD)]);
    assert_eq!(drops(&scala), []);
    app.end();
}

#[test]
fn a_copy_shows_at_the_mouse_until_the_drop() {
    let (scala, app) = launch(vec![style(
        CARD,
        vec![StyleProperty::Background(crate::protocol::Color {
            red: 255,
            green: 0,
            blue: 0,
            alpha: 255,
        })],
    )]);
    assert_eq!(cards_shown(&scala), 1);
    drag_card_to(&app, 150.0, 100.0);
    assert_eq!(cards_shown(&scala), 2);
    let boxes: Vec<_> = (app.painted_boxes().into_iter())
        .map(|(place, _)| place)
        .collect();
    // The mouse went down at 10, 10 and the drag started at 15, 10.
    assert_eq!(boxes, [(0.0, 0.0, 80.0, 20.0), (135.0, 90.0, 80.0, 20.0)]);
    app.button_up(150.0, 100.0, MouseButton::Left);
    assert_eq!(cards_shown(&scala), 1);
    app.end();
}

#[test]
fn escape_ends_the_drag_and_no_node_gets_the_key() {
    let (scala, app) = launch(vec![
        listen_to(1, &[EventKind::KeyDown]),
        Command::SetFocusability {
            id: NodeId(1),
            focusability: Focusability::Focusable,
        },
        Command::FocusNode { id: NodeId(1) },
    ]);
    drag_card_to(&app, 150.0, 100.0);
    app.key("escape");
    assert_eq!(cards_shown(&scala), 1);
    app.button_up(150.0, 100.0, MouseButton::Left);
    assert_eq!(scala.events(), []);
    // With no drag, Escape is a normal key.
    app.key("escape");
    assert_eq!(scala.events().len(), 1);
    app.end();
}

#[test]
fn the_inner_target_that_accepts_the_kind_gets_the_drop() {
    for (kind, target) in [("card", INNER), ("other", RIGHT)] {
        let (scala, app) = launch(vec![drag_drop(INNER, None, &[kind])]);
        drop_at(&app, 150.0, 25.0);
        assert_eq!(drops(&scala), [(target, CARD)], "INNER accepts {kind}");
        app.end();
    }
}

#[test]
fn a_drop_on_no_target_sends_nothing() {
    let (scala, app) = launch(vec![]);
    drop_at(&app, 250.0, 100.0);
    assert_eq!(scala.events(), []);
    app.end();
}

#[test]
fn an_element_does_not_accept_itself_or_what_it_is_in() {
    let (scala, app) = launch(vec![
        // The card and an element in it accept cards.
        create(12, NodeKind::Div),
        style(12, vec![high(20.0)]),
        insert(CARD, 0, 12),
        drag_drop(CARD, Some("card"), &["card"]),
        drag_drop(12, None, &["card"]),
    ]);
    drop_at(&app, 40.0, 10.0);
    assert_eq!(drops(&scala), [(LEFT, CARD)]);
    app.end();
}

/// GPUI knows the element at the mouse only after the layout, so a size in this style has no effect.
#[test]
fn the_drag_over_style_shows_only_on_a_target_that_accepts() {
    let over = |id| {
        let background = StyleProperty::Background(crate::protocol::Color {
            red: 0,
            green: 0,
            blue: 255,
            alpha: 255,
        });
        style_in(id, StyleState::DragOver, vec![background])
    };
    let (scala, app) = launch(vec![
        over(RIGHT),
        over(LEFT),
        over(INNER),
        drag_drop(INNER, None, &["other"]),
        drag_drop(LEFT, None, &["other"]),
    ]);
    let boxes = || -> Vec<_> { (app.painted_boxes().into_iter()).map(|it| it.0).collect() };
    app.move_to(150.0, 100.0);
    assert_eq!(boxes(), []);
    drag_card_to(&app, 50.0, 100.0);
    assert_eq!(boxes(), []);
    app.move_with(150.0, 25.0, Some(MouseButton::Left));
    assert_eq!(boxes(), [(100.0, 0.0, 100.0, 200.0)]);
    app.button_up(150.0, 25.0, MouseButton::Left);
    assert_eq!(boxes(), []);
    assert_eq!(drops(&scala), [(RIGHT, CARD)]);
    app.end();
}

#[test]
fn a_node_that_is_gone_or_changes_its_kind_during_the_drag_is_not_dropped() {
    let gone = vec![
        Command::RemoveChild {
            parent: NodeId(LEFT),
            child: NodeId(CARD),
        },
        Command::RemoveNode { id: NodeId(CARD) },
    ];
    for change in [gone, vec![drag_drop(CARD, Some("other"), &[])]] {
        let (scala, app) = launch(vec![]);
        drag_card_to(&app, 150.0, 100.0);
        send(&scala, &app, &change);
        app.button_up(150.0, 100.0, MouseButton::Left);
        assert_eq!(scala.events(), []);
        app.end();
    }
}

/// `draggable` can come and go while a person presses the element.
#[test]
fn a_press_stays_when_the_drag_comes_and_goes() {
    let (scala, app) = launch(vec![drag_drop(CARD, None, &[])]);
    app.button_down(10.0, 10.0, MouseButton::Left);
    send(&scala, &app, &[drag_drop(CARD, Some("card"), &["card"])]);
    send(&scala, &app, &[drag_drop(CARD, None, &[])]);
    app.button_up(10.0, 10.0, MouseButton::Left);
    assert_eq!(scala.clicks(), [NodeId(CARD)]);
    app.end();
}

/// The copy has each kind of element, and it changes nothing of the original.
#[test]
fn the_copy_of_a_card_with_a_field_a_list_and_a_canvas_changes_nothing() {
    let field = 40;
    let list = 41;
    let config = vec![
        create(field, NodeKind::TextField),
        Command::SetFieldText {
            id: NodeId(field),
            revision: TextRevision(0),
            update: TextUpdate::Replace,
            text: "typed".to_owned(),
        },
        Command::SetFocusability {
            id: NodeId(field),
            focusability: Focusability::TabStop { index: 0 },
        },
        style(field, vec![wide(40.0)]),
        insert(CARD, 0, field),
        create(list, NodeKind::VirtualList),
        style(
            list,
            vec![
                high(20.0),
                StyleProperty::FlexGrow(FlexFactor::new(1.0).expect("a valid factor")),
            ],
        ),
        create(42, NodeKind::Div),
        insert(list, 0, 42),
        Command::SetRows {
            id: NodeId(list),
            count: RowCount::new(1).expect("a valid count"),
            height: AbsoluteLength::InPixels(pixels(20.0)),
            indexes: vec![RowIndex::new(0).expect("a valid index")],
        },
        insert(CARD, 0, list),
        create(43, NodeKind::Canvas),
        style(43, vec![wide(20.0), high(20.0)]),
        insert(CARD, 0, 43),
        create(44, NodeKind::Div),
        Command::SetLayer {
            id: NodeId(44),
            layer: Layer::Tooltip,
        },
        insert(CARD, 0, 44),
        style(CARD, vec![high(100.0)]),
    ];
    let (scala, app) = launch(config);
    send(&scala, &app, &[Command::FocusNode { id: NodeId(field) }]);
    let requests = scala.requests.borrow().len();
    app.type_text("!");
    drag_card_to(&app, 150.0, 100.0);
    assert_eq!(cards_shown(&scala), 2);
    let texts = scala.shim.drawn_texts();
    assert_eq!(texts.iter().filter(|text| *text == "typed!").count(), 2);
    app.type_text("?");
    assert_eq!(
        scala
            .shim
            .field_state(NodeId(field))
            .map(|field| field.text),
        Some("typed!?".to_owned())
    );
    assert_eq!(scala.requests.borrow().len(), requests);
    // After a key, GPUI finds no element at the mouse until the mouse moves.
    app.move_with(151.0, 100.0, Some(MouseButton::Left));
    app.button_up(151.0, 100.0, MouseButton::Left);
    assert_eq!(drops(&scala), [(RIGHT, CARD)]);
    app.end();
}

/// The text of the copy has the style of the elements around the original.
#[test]
fn the_copy_has_the_size_of_the_original() {
    let (scala, app) = launch(vec![
        // The card has the width of its column, and its height comes from the size of the text.
        Command::ClearStyle {
            id: NodeId(CARD),
            state: StyleState::Base,
            properties: vec![
                crate::protocol::StylePropertyName::Width,
                crate::protocol::StylePropertyName::Height,
            ],
        },
        style(
            CARD,
            vec![
                StyleProperty::MarginLeft(length(10.0)),
                StyleProperty::Background(crate::protocol::Color {
                    red: 1,
                    green: 1,
                    blue: 1,
                    alpha: 255,
                }),
            ],
        ),
        style(
            LEFT,
            vec![StyleProperty::TextSize(AbsoluteLength::InPixels(pixels(
                30.0,
            )))],
        ),
    ]);
    app.button_down(20.0, 10.0, MouseButton::Left);
    app.move_with(30.0, 10.0, Some(MouseButton::Left));
    app.move_with(150.0, 100.0, Some(MouseButton::Left));
    let boxes: Vec<_> = (app.painted_boxes().into_iter())
        .map(|(place, _)| place)
        .collect();
    let [original, copy] = boxes[..] else {
        panic!("not 2 boxes: {boxes:?}")
    };
    assert_eq!((original.0, original.2), (10.0, 90.0));
    assert_eq!((copy.2, copy.3), (original.2, original.3));
    assert_eq!((copy.0, copy.1), (150.0 - 20.0, 100.0 - 10.0));
    drop(scala);
    app.end();
}

/// The copy keeps the size that the card had at the start of the drag. Scala draws for the original only.
#[test]
fn a_canvas_in_the_copy_tells_scala_no_size() {
    let canvas = 43;
    let (scala, app) = launch(vec![
        create(canvas, NodeKind::Canvas),
        style(canvas, vec![high(20.0)]),
        insert(CARD, 0, canvas),
    ]);
    drag_card_to(&app, 150.0, 100.0);
    let before = scala.requests.borrow().len();
    send(&scala, &app, &[style(CARD, vec![wide(60.0)])]);
    app.move_with(151.0, 100.0, Some(MouseButton::Left));
    app.move_with(152.0, 100.0, Some(MouseButton::Left));
    assert_eq!(cards_shown(&scala), 2);
    assert_eq!(
        scala.requests.borrow()[before..],
        [Event::CanvasResized {
            node: NodeId(canvas),
            width: pixels(60.0),
            height: pixels(20.0),
        }]
    );
    app.end();
}

/// The files that Scala got, with the target.
fn dropped_files(scala: &Scala) -> Vec<(u64, Vec<String>)> {
    (scala.events().into_iter())
        .filter_map(|event| match event {
            Event::FilesDropped { target, files, .. } => {
                Some((target.0, files.into_iter().map(name_of).collect()))
            }
            _ => None,
        })
        .collect()
}

/// The path, or the ID and the name in a browser.
fn name_of(file: PickedFile) -> String {
    match file.place {
        FilePlace::Path { path } => path,
        FilePlace::Browser { id, name } => format!("{}:{name}", id.0),
    }
}

const FILES: &str = "gpui4s.files";

fn paths(paths: &[&str]) -> Vec<std::path::PathBuf> {
    paths.iter().map(Into::into).collect()
}

#[test]
fn files_from_another_app_go_to_the_inner_target_that_accepts_them() {
    let (scala, app) = launch(vec![
        drag_drop(INNER, None, &["card"]),
        drag_drop(RIGHT, None, &["card", FILES]),
    ]);
    let files = ["/tmp/한글 파일.txt", "/tmp/b c"];
    app.drag_files(110.0, 10.0, &paths(&files));
    app.move_files(120.0, 20.0);
    app.drop_files(120.0, 20.0);

    let event = Event::FilesDropped {
        target: NodeId(RIGHT),
        files: files
            .map(|path| PickedFile {
                place: FilePlace::Path {
                    path: path.to_owned(),
                },
                size: FileSize::default(),
                kind: FileKind::File,
            })
            .to_vec(),
        position: Position {
            x: pixels(120.0),
            y: pixels(20.0),
        },
        origin: Position {
            x: pixels(100.0),
            y: pixels(0.0),
        },
        width: pixels(100.0),
        height: pixels(200.0),
        modifiers: Modifiers::default(),
    };
    assert_eq!(scala.events(), [event]);
    app.end();
}

#[test]
fn files_with_no_target_or_that_leave_the_window_send_nothing() {
    let (scala, app) = launch(vec![drag_drop(RIGHT, None, &[FILES])]);
    // LEFT accepts only cards.
    app.drag_files(10.0, 100.0, &paths(&["/tmp/a"]));
    app.drop_files(10.0, 100.0);
    app.drag_files(110.0, 100.0, &paths(&["/tmp/a"]));
    app.leave_with_files();
    app.button_up(110.0, 100.0, MouseButton::Left);
    assert_eq!(scala.events(), []);
    app.end();
}

#[test]
fn files_are_not_the_card_that_a_person_dragged_before() {
    let (scala, app) = launch(vec![drag_drop(INNER, None, &[FILES])]);
    drop_at(&app, 110.0, 100.0);
    assert_eq!(drops(&scala), [(RIGHT, CARD)]);
    scala.forget();

    app.drag_files(110.0, 100.0, &paths(&["/tmp/a"]));
    app.drop_files(110.0, 100.0);
    assert_eq!(scala.events(), []);

    // The other way round, a card is not the files from before.
    app.drag_files(110.0, 10.0, &paths(&["/tmp/a"]));
    app.drop_files(110.0, 10.0);
    assert_eq!(dropped_files(&scala), [(INNER, vec!["/tmp/a".to_owned()])]);
    scala.forget();
    drop_at(&app, 110.0, 100.0);
    assert_eq!(drops(&scala), [(RIGHT, CARD)]);
    app.end();
}

#[test]
fn a_file_name_that_is_not_unicode_gets_a_replacement_character() {
    use std::os::unix::ffi::OsStringExt;

    let (scala, app) = launch(vec![drag_drop(RIGHT, None, &[FILES])]);
    let wrong = std::ffi::OsString::from_vec(b"/tmp/\xff".to_vec());
    app.drag_files(110.0, 10.0, &[wrong.into()]);
    app.drop_files(110.0, 10.0);
    let expected = vec!["/tmp/\u{fffd}".to_owned()];
    assert_eq!(dropped_files(&scala), [(RIGHT, expected)]);
    app.end();
}

#[test]
fn the_drag_over_style_shows_for_files_only_on_a_target_that_accepts_them() {
    let green = crate::protocol::Color {
        red: 0,
        green: 255,
        blue: 0,
        alpha: 255,
    };
    let over = |id| {
        style_in(
            id,
            StyleState::DragOver,
            vec![StyleProperty::Background(green)],
        )
    };
    let (_scala, app) = launch(vec![
        drag_drop(RIGHT, None, &["card", FILES]),
        over(LEFT),
        over(RIGHT),
    ]);
    let is_green = |app: &TestApp| {
        (app.painted_boxes().iter()).any(|(_, color)| *color == gpui::rgba(0x00ff00ff).into())
    };
    app.drag_files(110.0, 100.0, &paths(&["/tmp/a"]));
    app.move_files(111.0, 100.0);
    assert!(is_green(&app));
    app.move_files(10.0, 100.0);
    assert!(!is_green(&app));
    app.leave_with_files();
    assert!(!is_green(&app));
    app.end();
}

fn browser_files() -> Vec<PickedFile> {
    let file = |id, name: &str, kind| PickedFile {
        place: FilePlace::Browser {
            id: FileId(id),
            name: name.to_owned(),
        },
        size: FileSize::new(id).unwrap(),
        kind,
    };
    vec![
        file(1, "한글 파일 1.txt", FileKind::File),
        file(2, "폴더", FileKind::Folder),
    ]
}

#[test]
fn files_of_a_browser_arrive_with_the_drop() {
    let (scala, app) = launch(vec![
        drag_drop(INNER, None, &["card"]),
        drag_drop(RIGHT, None, &[FILES]),
    ]);
    let step = |step, x, y| {
        scala.shim.drag_files_in(step, x, y);
        app.run_until_parked();
    };
    step(FilesDrag::Enter, 10.0, 100.0);
    step(FilesDrag::Move, 110.0, 10.0);
    assert_eq!(scala.events(), []);
    let files = browser_files();
    step(FilesDrag::Drop { files }, 120.0, 20.0);

    let events = scala.events();
    let [
        Event::FilesDropped {
            target,
            files,
            position,
            ..
        },
    ] = events.as_slice()
    else {
        panic!("{events:?}");
    };
    assert_eq!((target.0, files), (RIGHT, &browser_files()));
    assert_eq!((position.x.value(), position.y.value()), (120.0, 20.0));
    app.end();
}

#[test]
fn files_of_a_browser_with_no_target_or_that_leave_send_nothing_and_are_not_in_the_next_drop() {
    let (scala, app) = launch(vec![drag_drop(RIGHT, None, &[FILES])]);
    let step = |step, x| {
        scala.shim.drag_files_in(step, x, 100.0);
        app.run_until_parked();
    };
    step(FilesDrag::Enter, 10.0);
    let files = browser_files();
    step(FilesDrag::Drop { files }, 10.0);
    step(FilesDrag::Enter, 110.0);
    step(FilesDrag::Leave, 110.0);
    app.button_up(110.0, 100.0, MouseButton::Left);
    assert_eq!(scala.events(), []);

    app.drag_files(110.0, 100.0, &paths(&["/tmp/a"]));
    app.drop_files(110.0, 100.0);
    let expected = vec!["/tmp/a".to_owned()];
    assert_eq!(dropped_files(&scala), [(RIGHT, expected)]);
    app.end();
}

#[test]
fn the_drag_over_style_shows_for_files_of_a_browser() {
    let red = crate::protocol::Color {
        red: 255,
        green: 0,
        blue: 0,
        alpha: 255,
    };
    let (scala, app) = launch(vec![
        drag_drop(RIGHT, None, &[FILES]),
        style_in(
            RIGHT,
            StyleState::DragOver,
            vec![StyleProperty::Background(red)],
        ),
    ]);
    let is_red_after = |step| {
        scala.shim.drag_files_in(step, 110.0, 100.0);
        app.run_until_parked();
        (app.painted_boxes().iter()).any(|(_, color)| *color == gpui::rgba(0xff0000ff).into())
    };
    assert!(!is_red_after(FilesDrag::Leave));
    assert!(is_red_after(FilesDrag::Enter));
    assert!(!is_red_after(FilesDrag::Leave));
    app.end();
}

#[test]
fn files_of_a_browser_go_to_the_place_of_the_drop_also_with_no_move_to_it() {
    let (scala, app) = launch(vec![drag_drop(RIGHT, None, &[FILES])]);
    scala.shim.drag_files_in(FilesDrag::Enter, 10.0, 100.0);
    app.run_until_parked();
    let files = browser_files();
    scala
        .shim
        .drag_files_in(FilesDrag::Drop { files }, 110.0, 100.0);
    app.run_until_parked();
    let expected = vec!["1:한글 파일 1.txt".to_owned(), "2:폴더".to_owned()];
    assert_eq!(dropped_files(&scala), [(RIGHT, expected)]);
    app.end();
}
