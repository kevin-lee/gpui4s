//! The tests of the retained tree. Some of them write and check the files in
//! `protocol-fixtures/trees/`, which `ReferenceTreeFixtureSpec` in `gpui4s-testkit` checks too.
//!
//! A file has the batches of one app. After each batch it has the text of the error, if there is
//! one, and the tree as a batch of commands (`RetainedTree::to_commands`).
//! `GPUI4S_WRITE_FIXTURES=1 cargo test -p gpui4s-shim-core tree` writes the files.

use std::collections::BTreeSet;
use std::fs;
use std::path::PathBuf;

use proptest::collection::vec;
use proptest::prelude::*;

use super::*;
use crate::protocol::property_tests::any_style_property;
use crate::protocol::{
    Alignment, Color, Display, Easing, EventKind, FlexDirection, ImageColors, MenuItem, MenuMark,
    Millis, Modifiers, ObjectFit, Opacity, PathCount, Pixels, Placement, Position, Repeat,
    Shortcut, Side, StylePropertyName, encode_commands,
};
use crate::protocol::{Paint, TextAlign};

fn node(id: u64) -> NodeId {
    NodeId(id)
}

fn index(value: u32) -> ChildIndex {
    ChildIndex::new(value).expect("a valid index")
}

fn create(id: u64, kind: NodeKind) -> Command {
    Command::CreateNode { id: node(id), kind }
}

fn insert(parent: u64, at: u32, child: u64) -> Command {
    Command::InsertChild {
        parent: node(parent),
        index: index(at),
        child: node(child),
    }
}

fn move_child(parent: u64, from: u32, to: u32) -> Command {
    Command::MoveChild {
        parent: node(parent),
        from: index(from),
        to: index(to),
    }
}

fn remove_child(parent: u64, child: u64) -> Command {
    Command::RemoveChild {
        parent: node(parent),
        child: node(child),
    }
}

fn remove(id: u64) -> Command {
    Command::RemoveNode { id: node(id) }
}

fn text(id: u64, text: &str) -> Command {
    Command::SetText {
        id: node(id),
        text: text.to_owned(),
    }
}

fn style(id: u64, properties: Vec<StyleProperty>) -> Command {
    Command::SetStyle {
        id: node(id),
        state: StyleState::Base,
        properties,
    }
}

fn style_in(id: u64, state: StyleState, properties: Vec<StyleProperty>) -> Command {
    Command::SetStyle {
        id: node(id),
        state,
        properties,
    }
}

fn clear_in(id: u64, state: StyleState, properties: Vec<StylePropertyName>) -> Command {
    Command::ClearStyle {
        id: node(id),
        state,
        properties,
    }
}

fn clear(id: u64, properties: Vec<StylePropertyName>) -> Command {
    Command::ClearStyle {
        id: node(id),
        state: StyleState::Base,
        properties,
    }
}

fn listen(id: u64, events: &[EventKind]) -> Command {
    Command::SetListeners {
        id: node(id),
        events: Listeners::new(events),
    }
}

fn focusability(id: u64, focusability: Focusability) -> Command {
    Command::SetFocusability {
        id: node(id),
        focusability,
    }
}

fn focus(id: u64) -> Command {
    Command::FocusNode { id: node(id) }
}

fn bytes(format: ImageFormat, bytes: &[u8]) -> ImageSource {
    ImageSource::Bytes {
        format,
        bytes: bytes.into(),
    }
}

fn add_image(id: u64, source: ImageSource) -> Command {
    Command::AddImage {
        id: ImageId(id),
        source,
    }
}

fn remove_image(id: u64) -> Command {
    Command::RemoveImage { id: ImageId(id) }
}

fn show(id: u64, image: u64) -> Command {
    Command::SetImage {
        id: node(id),
        image: ImageId(image),
    }
}

fn field_text(id: u64, revision: u64, update: TextUpdate, text: &str) -> Command {
    Command::SetFieldText {
        id: node(id),
        revision: TextRevision(revision),
        update,
        text: text.to_owned(),
    }
}

fn placeholder(id: u64, text: &str) -> Command {
    Command::SetPlaceholder {
        id: node(id),
        text: text.to_owned(),
    }
}

/// Says that the children of a list with `count` rows of 20 pixels are these rows.
fn set_rows(id: u64, count: u32, indexes: &[u32]) -> Command {
    Command::SetRows {
        id: node(id),
        count: RowCount::new(count).expect("a valid count"),
        height: AbsoluteLength::InPixels(Pixels::new(20.0).expect("valid pixels")),
        indexes: indexes
            .iter()
            .map(|index| RowIndex::new(*index).expect("a valid index"))
            .collect(),
    }
}

fn set_actions(id: u64, actions: &[&str]) -> Command {
    Command::SetActions {
        id: node(id),
        actions: actions.iter().map(|&action| action.to_owned()).collect(),
    }
}

/// Each binding is a key with the secondary modifier, and the name of its action.
fn bind(bindings: &[(&str, &str)]) -> Command {
    Command::SetKeyBindings {
        bindings: (bindings.iter())
            .map(|&(key, action)| KeyBinding {
                shortcut: Shortcut {
                    key: key.to_owned(),
                    modifiers: Modifiers::default(),
                    secondary: true,
                },
                action: action.to_owned(),
            })
            .collect(),
    }
}

fn image_style(id: u64, object_fit: ObjectFit) -> Command {
    Command::SetImageStyle {
        id: node(id),
        style: ImageStyle {
            object_fit,
            colors: ImageColors::Grayscale,
        },
    }
}

fn open(window: u64, root: u64) -> Command {
    Command::OpenWindow {
        id: WindowId(window),
        role: if window == 1 {
            WindowRole::Main
        } else {
            WindowRole::Extra
        },
        options: WindowOptions {
            title: "title".to_owned(),
            width: Pixels::new(10.0).expect("valid pixels"),
            height: Pixels::new(20.0).expect("valid pixels"),
            minimum: None,
        },
        root_node: node(root),
    }
}

fn close(window: u64) -> Command {
    Command::CloseWindow {
        id: WindowId(window),
    }
}

fn title(window: u64, title: &str) -> Command {
    Command::SetWindowTitle {
        id: WindowId(window),
        title: title.to_owned(),
    }
}

/// 1 is a `Div` with the children 2 (`Div`) and 3 (`Text`). 2 has the child 4 (`Div`). 5 (`Div`)
/// has no parent. The window 1 shows 1. 6 (`Img`) and 7 (`Svg`) have no parent and no image. The image
/// 1 is a PNG, and the image 2 is an SVG. 8 (`TextField`) has no parent and no text.
/// 9 (`VirtualList`) has no parent and no rows. 13 (`Canvas`) has no parent and shows nothing.
/// `ReferenceTreeSpec` has the same tree.
fn setup() -> Vec<Command> {
    vec![
        create(13, NodeKind::Canvas),
        create(1, NodeKind::Div),
        create(2, NodeKind::Div),
        create(3, NodeKind::Text),
        create(4, NodeKind::Div),
        create(5, NodeKind::Div),
        create(6, NodeKind::Img),
        create(7, NodeKind::Svg),
        create(8, NodeKind::TextField),
        create(9, NodeKind::VirtualList),
        add_image(1, bytes(ImageFormat::Png, &[1, 2])),
        add_image(2, bytes(ImageFormat::Svg, b"<svg/>")),
        insert(1, 0, 2),
        insert(1, 1, 3),
        insert(2, 0, 4),
        open(1, 1),
    ]
}

fn tree_after(commands: Vec<Command>) -> RetainedTree {
    let mut tree = RetainedTree::default();
    tree.apply_all(setup()).expect("the setup is valid");
    tree.apply_all(commands).expect("the commands are valid");
    tree
}

fn children(tree: &RetainedTree, id: u64) -> Vec<u64> {
    match tree.node(node(id)) {
        Some(node) => node.children().iter().map(|child| child.0).collect(),
        None => Vec::new(),
    }
}

fn set_transition(id: u64, transition: Option<Transition>) -> Command {
    Command::SetTransition {
        id: node(id),
        transition,
    }
}

fn set_animation(id: u64, animation: Option<Animation>) -> Command {
    Command::SetAnimation {
        id: node(id),
        animation,
    }
}

fn a_transition(millis: u32) -> Option<Transition> {
    Some(Transition {
        duration: Millis::new(millis).expect("a valid time"),
        easing: Easing::EaseOut,
    })
}

/// An animation of the opacity. The style of an animation can have any property.
fn an_animation(millis: u32) -> Option<Animation> {
    let opacity = |value| StyleProperty::Opacity(Opacity::new(value).expect("a valid opacity"));
    Some(Animation {
        from: vec![opacity(0.0), StyleProperty::Display(Display::Flex)],
        to: vec![opacity(1.0)],
        duration: Millis::new(millis).expect("a valid time"),
        easing: Easing::Linear,
        repeat: Repeat::Alternate,
    })
}

fn set_drag_drop(id: u64, drag: Option<&str>, drops: &[&str]) -> Command {
    Command::SetDragDrop {
        id: node(id),
        drag: drag.map(str::to_owned),
        drops: drops.iter().map(|&kind| kind.to_owned()).collect(),
    }
}

/// A canvas with these texts.
fn set_drawing(id: u64, texts: &[&str]) -> Command {
    let paint = |text: &&str| Paint::Text {
        content: (*text).to_owned(),
        position: Position {
            x: Pixels::ZERO,
            y: Pixels::ZERO,
        },
        align: TextAlign::Start,
        size: None,
        color: None,
    };
    Command::SetDrawing {
        id: node(id),
        paints: texts.iter().map(paint).collect(),
    }
}

fn set_layer(id: u64, layer: Layer) -> Command {
    Command::SetLayer {
        id: node(id),
        layer,
    }
}

fn below() -> Placement {
    Placement::Beside {
        side: Side::Below,
        alignment: Alignment::Start,
        gap: Pixels::new(4.0).expect("valid pixels"),
    }
}

fn error_cases() -> Vec<(Command, TreeError)> {
    let unknown_node = TreeError::UnknownNode { id: node(99) };
    let not_a_div = TreeError::WrongKind {
        id: node(3),
        expected: NodeKind::Div,
    };
    let in_use = |id| TreeError::NodeInUse { id: node(id) };
    let too_large = |at, size| TreeError::IndexOutOfRange {
        parent: node(1),
        index: index(at),
        size,
    };
    let cycle = |parent, child| TreeError::Cycle {
        parent: node(parent),
        child: node(child),
    };
    let unknown_window = TreeError::UnknownWindow { id: WindowId(2) };
    let unknown_image = TreeError::UnknownImage { id: ImageId(99) };
    let wrong = |id, expected| TreeError::WrongKind {
        id: node(id),
        expected,
    };
    vec![
        (
            create(1, NodeKind::Text),
            TreeError::DuplicateNode { id: node(1) },
        ),
        (remove(99), unknown_node),
        (remove(2), in_use(2)),
        (remove(1), in_use(1)),
        (insert(99, 0, 5), unknown_node),
        (insert(1, 0, 99), unknown_node),
        (insert(3, 0, 5), not_a_div),
        (insert(1, 3, 5), too_large(3, 2)),
        (insert(5, 0, 4), in_use(4)),
        (insert(5, 0, 1), in_use(1)),
        (insert(5, 0, 5), cycle(5, 5)),
        (insert(4, 0, 1), cycle(4, 1)),
        (move_child(1, 2, 0), too_large(2, 2)),
        (move_child(1, 0, 2), too_large(2, 2)),
        (move_child(3, 0, 0), not_a_div),
        (move_child(99, 0, 0), unknown_node),
        (
            remove_child(1, 4),
            TreeError::NotAChild {
                parent: node(1),
                child: node(4),
            },
        ),
        (remove_child(1, 99), unknown_node),
        (remove_child(3, 1), not_a_div),
        (
            text(1, "a"),
            TreeError::WrongKind {
                id: node(1),
                expected: NodeKind::Text,
            },
        ),
        (text(99, "a"), unknown_node),
        (style(3, vec![]), not_a_div),
        (style(99, vec![]), unknown_node),
        (clear(3, vec![]), not_a_div),
        (clear(99, vec![]), unknown_node),
        (listen(3, &[]), not_a_div),
        (listen(99, &[]), unknown_node),
        (focusability(3, Focusability::Focusable), not_a_div),
        (focusability(99, Focusability::Focusable), unknown_node),
        (focus(3), not_a_div),
        (focus(99), unknown_node),
        (focus(1), TreeError::NotFocusable { id: node(1) }),
        (open(1, 5), TreeError::DuplicateWindow { id: WindowId(1) }),
        (open(2, 4), in_use(4)),
        (open(2, 1), in_use(1)),
        (open(2, 99), unknown_node),
        (close(2), unknown_window),
        (title(2, "a"), unknown_window),
        (Command::AskBeforeQuit, TreeError::NoCloseQuestion),
        (
            remove(u64::MAX),
            TreeError::UnknownNode { id: node(u64::MAX) },
        ),
        (insert(6, 0, 5), wrong(6, NodeKind::Div)),
        (insert(7, 0, 5), wrong(7, NodeKind::Div)),
        (text(6, "a"), wrong(6, NodeKind::Text)),
        (text(7, "a"), wrong(7, NodeKind::Text)),
        (show(99, 1), unknown_node),
        (show(1, 1), wrong(1, NodeKind::Img)),
        (show(3, 1), wrong(3, NodeKind::Img)),
        (show(6, 99), unknown_image),
        (show(7, 99), unknown_image),
        (show(7, 1), TreeError::NotSvg { id: ImageId(1) }),
        (image_style(99, ObjectFit::Fill), unknown_node),
        (image_style(1, ObjectFit::Fill), wrong(1, NodeKind::Img)),
        (image_style(3, ObjectFit::Fill), wrong(3, NodeKind::Img)),
        (image_style(7, ObjectFit::Fill), wrong(7, NodeKind::Img)),
        (
            add_image(1, ImageSource::Uri { uri: "a".into() }),
            TreeError::DuplicateImage { id: ImageId(1) },
        ),
        (remove_image(99), unknown_image),
        (insert(8, 0, 5), wrong(8, NodeKind::Div)),
        (text(8, "a"), wrong(8, NodeKind::Text)),
        (show(8, 1), wrong(8, NodeKind::Img)),
        (image_style(8, ObjectFit::Fill), wrong(8, NodeKind::Img)),
        (focus(8), TreeError::NotFocusable { id: node(8) }),
        (field_text(99, 0, TextUpdate::Correct, "a"), unknown_node),
        (
            field_text(1, 0, TextUpdate::Correct, "a"),
            wrong(1, NodeKind::TextField),
        ),
        (
            field_text(3, 0, TextUpdate::Correct, "a"),
            wrong(3, NodeKind::TextField),
        ),
        (placeholder(99, "a"), unknown_node),
        (placeholder(6, "a"), wrong(6, NodeKind::TextField)),
        (set_rows(99, 1, &[]), unknown_node),
        (set_rows(1, 1, &[]), wrong(1, NodeKind::VirtualList)),
        (set_rows(3, 1, &[]), wrong(3, NodeKind::VirtualList)),
        (set_rows(9, 1, &[0]), TreeError::WrongRows { id: node(9) }),
        (text(9, "a"), wrong(9, NodeKind::Text)),
        (show(9, 1), wrong(9, NodeKind::Img)),
        (placeholder(9, "a"), wrong(9, NodeKind::TextField)),
        (set_actions(99, &["a"]), unknown_node),
        (set_actions(3, &["a"]), not_a_div),
        (set_layer(99, Layer::Tooltip), unknown_node),
        (set_drag_drop(99, None, &[]), unknown_node),
        (set_drag_drop(3, None, &[]), not_a_div),
        (set_drawing(99, &[]), unknown_node),
        (set_drawing(1, &[]), wrong(1, NodeKind::Canvas)),
        (set_drawing(3, &[]), wrong(3, NodeKind::Canvas)),
        (insert(13, 0, 5), wrong(13, NodeKind::Div)),
        (text(13, "a"), wrong(13, NodeKind::Text)),
        (show(13, 1), wrong(13, NodeKind::Img)),
        (image_style(13, ObjectFit::Fill), wrong(13, NodeKind::Img)),
        (placeholder(13, "a"), wrong(13, NodeKind::TextField)),
        (set_rows(13, 1, &[]), wrong(13, NodeKind::VirtualList)),
        (set_layer(13, Layer::Tooltip), wrong(13, NodeKind::Div)),
        (set_transition(99, None), unknown_node),
        (set_transition(3, None), not_a_div),
        (set_animation(99, None), unknown_node),
        (set_animation(3, None), not_a_div),
        (set_layer(3, Layer::Tooltip), not_a_div),
        (set_layer(9, Layer::Tooltip), wrong(9, NodeKind::Div)),
    ]
}

/// Valid commands of each kind. The error after them must undo all of them.
fn commands_to_undo() -> Vec<Command> {
    vec![
        create(50, NodeKind::Text),
        text(50, "new"),
        insert(1, 1, 50),
        text(3, "changed"),
        style(1, vec![StyleProperty::Display(Display::Flex)]),
        listen(2, &[EventKind::Click]),
        focusability(1, Focusability::TabStop { index: 1 }),
        focus(1),
        move_child(1, 0, 2),
        remove_child(1, 2),
        remove(2),
        create(2, NodeKind::Text),
        title(1, "changed"),
        open(9, 5),
        close(1),
        ask("undo"),
        Command::AskBeforeQuit,
        show(6, 1),
        show(7, 2),
        image_style(6, ObjectFit::Cover),
        add_image(3, ImageSource::Uri { uri: "new".into() }),
        set_layer(5, Layer::Tooltip),
        set_drawing(13, &["changed"]),
        set_drag_drop(5, Some("a"), &["b"]),
        set_transition(5, a_transition(200)),
        set_animation(5, an_animation(200)),
        remove_image(1),
        field_text(8, 3, TextUpdate::Replace, "changed"),
        placeholder(8, "changed"),
        create(51, NodeKind::Text),
        insert(9, 0, 51),
        set_rows(9, 5, &[4]),
        set_actions(1, &["undo"]),
        bind(&[("z", "undo")]),
        set_menus(&[("undo", "undo")]),
        choose_files(1),
        choose_save_path(2),
        Command::WriteClipboard {
            text: "copied".to_owned(),
        },
        Command::ReadClipboard {
            request: RequestId(1),
        },
        Command::Quit,
    ]
}

fn ask(message: &str) -> Command {
    Command::SetCloseQuestion {
        question: CloseQuestion {
            message: message.to_owned(),
            detail: "detail".to_owned(),
            wait_label: "wait".to_owned(),
            quit_label: "quit".to_owned(),
        },
    }
}

#[test]
fn the_close_question_is_the_last_one_and_an_error_gives_the_earlier_one_back() {
    let mut tree = tree_after(vec![ask("a"), ask("b")]);
    let message = |tree: &RetainedTree| tree.close_question().map(|all| all.message.clone());
    assert_eq!(message(&tree), Some("b".to_owned()));

    let changes = tree.apply_all(vec![Command::AskBeforeQuit]);
    assert_eq!(changes.map(|all| all.tasks), Ok(vec![WindowTask::Ask]));
    for command in [ask("c"), Command::ClearCloseQuestion] {
        assert!(tree.apply_all(vec![command, remove(99)]).is_err());
        assert_eq!(message(&tree), Some("b".to_owned()));
    }

    let cleared = tree.apply_all(vec![Command::ClearCloseQuestion]);
    assert_eq!(cleared, Ok(Changes::default()));
    assert_eq!(message(&tree), None);
    assert_eq!(
        tree.apply_all(vec![Command::AskBeforeQuit]),
        Err(TreeError::NoCloseQuestion)
    );
}

#[test]
fn the_key_bindings_are_the_last_ones_and_an_error_gives_the_earlier_ones_back() {
    let mut tree = tree_after(vec![bind(&[("a", "old")]), bind(&[("b", "new")])]);
    let keys = |tree: &RetainedTree| -> Vec<String> {
        (tree.key_bindings().iter())
            .map(|binding| binding.shortcut.key.clone())
            .collect()
    };
    assert_eq!(keys(&tree), ["b"]);
    let failed = tree.apply_all(vec![bind(&[]), bind(&[("c", "c")]), remove(99)]);
    assert!(failed.is_err());
    assert_eq!(keys(&tree), ["b"]);
    // Nothing looks different.
    let changes = tree.apply_all(vec![bind(&[]), set_actions(2, &["a"])]);
    assert_eq!(changes, Ok(Changes::default()));
    assert!(tree.key_bindings().is_empty());
}

fn menu(title: &str, action: &str) -> Menu {
    Menu {
        title: title.to_owned(),
        items: vec![MenuItem::Call {
            label: title.to_owned(),
            action: action.to_owned(),
            mark: MenuMark::Unchecked,
        }],
    }
}

fn set_menus(menus: &[(&str, &str)]) -> Command {
    Command::SetMenus {
        menus: (menus.iter())
            .map(|(title, action)| menu(title, action))
            .collect(),
    }
}

fn choose_files(request: u64) -> Command {
    Command::ChoosePaths {
        request: RequestId(request),
        kind: PathKind::Files,
        options: OpenOptions {
            count: PathCount::Many,
            button_label: Some("가져오기".to_owned()),
        },
    }
}

fn choose_save_path(request: u64) -> Command {
    Command::ChooseSavePath {
        request: RequestId(request),
        options: SaveOptions {
            folder: None,
            name: Some("한글 파일.txt".to_owned()),
        },
    }
}

#[test]
fn the_menus_are_the_last_ones_and_an_error_gives_the_earlier_ones_back() {
    let show = Changes {
        tasks: vec![WindowTask::ShowMenus],
        ..Changes::default()
    };
    let mut tree = RetainedTree::default();
    let changes = tree.apply_all(vec![
        set_menus(&[("Old", "old")]),
        set_menus(&[("File", "save")]),
    ]);
    assert_eq!(changes, Ok(show.clone()));
    assert_eq!(tree.menus(), [menu("File", "save")]);

    let failed = tree.apply_all(vec![set_menus(&[]), set_menus(&[("B", "b")]), remove(99)]);
    assert!(failed.is_err());
    assert_eq!(tree.menus(), [menu("File", "save")]);
    // The items show their keys.
    assert_eq!(
        tree.apply_all(vec![bind(&[("s", "save")])]),
        Ok(show.clone())
    );
    // An item can become gray.
    let check = Changes {
        tasks: vec![WindowTask::CheckMenus],
        ..Changes::default()
    };
    let actions = vec![create(1, NodeKind::Div), set_actions(1, &["save"])];
    let changes = tree.apply_all(actions).map(|changes| changes.tasks);
    assert_eq!(changes, Ok(check.tasks));
    assert_eq!(tree.apply_all(vec![set_menus(&[])]), Ok(show));
    assert_eq!(tree.apply_all(vec![bind(&[])]), Ok(Changes::default()));
}

#[test]
fn a_file_dialog_changes_no_tree_and_is_a_task() {
    let mut tree = RetainedTree::default();
    let changes = tree.apply_all(vec![choose_files(1), choose_save_path(2)]);
    let tasks = vec![
        WindowTask::ChoosePaths {
            request: RequestId(1),
            kind: PathKind::Files,
            options: OpenOptions {
                count: PathCount::Many,
                button_label: Some("가져오기".to_owned()),
            },
        },
        WindowTask::ChooseSavePath {
            request: RequestId(2),
            options: SaveOptions {
                folder: None,
                name: Some("한글 파일.txt".to_owned()),
            },
        },
    ];
    assert_eq!(
        changes,
        Ok(Changes {
            tasks,
            ..Changes::default()
        })
    );
    assert_eq!(tree, RetainedTree::default());
}

#[test]
fn each_command_that_is_not_valid_gives_its_error_and_the_batch_changes_nothing() {
    let before = tree_after(vec![]);
    for (command, error) in error_cases() {
        let mut tree = before.clone();
        assert_eq!(
            tree.apply_all(vec![command.clone()]),
            Err(error),
            "{command:?}"
        );
        assert_eq!(tree, before, "{command:?}");
    }

    let mut tree = before.clone();
    let mut batch = commands_to_undo();
    tree.clone()
        .apply_all(batch.clone())
        .expect("the commands are valid without the last one");
    batch.push(remove(99));
    assert_eq!(
        tree.apply_all(batch),
        Err(TreeError::UnknownNode { id: node(99) })
    );
    assert_eq!(tree, before);
}

#[test]
fn a_node_tracks_clicks_from_its_first_click_listener_on() {
    let tracks = |tree: &RetainedTree| match tree.node(node(1)) {
        Some(Node::Div(div)) => div.frame.tracks_clicks,
        other => panic!("not a div: {other:?}"),
    };
    let mut tree = RetainedTree::default();
    tree.apply_all(vec![create(1, NodeKind::Div)])
        .expect("valid");
    assert!(!tracks(&tree));

    tree.apply_all(vec![listen(1, &[])]).expect("valid");
    assert!(!tracks(&tree));

    tree.apply_all(vec![listen(1, &[EventKind::Click]), remove(9)])
        .expect_err("the node 9 does not exist");
    assert!(!tracks(&tree), "the batch changes nothing");

    tree.apply_all(vec![listen(1, &[EventKind::Click])])
        .expect("valid");
    assert!(tracks(&tree));

    tree.apply_all(vec![listen(1, &[])]).expect("valid");
    assert!(tracks(&tree));
}

#[test]
fn a_focus_is_a_task_and_only_a_node_that_can_have_it_gets_it() {
    let mut tree = tree_after(vec![focusability(4, Focusability::Focusable)]);
    let expected = Changes {
        redraw: false,
        redraw_windows: None,
        tasks: vec![WindowTask::Focus { id: node(4) }],
        fields: vec![],
    };
    assert_eq!(tree.apply_all(vec![focus(4)]), Ok(expected));
    assert!(tree.is_focusable(node(4)));
    assert!(!tree.is_focusable(node(3)), "a text");

    tree.apply_all(vec![focusability(4, Focusability::NotFocusable)])
        .expect("valid");
    assert!(!tree.is_focusable(node(4)));
    match tree.node(node(4)) {
        Some(Node::Div(div)) => assert!(div.frame.has_state, "it keeps its ID"),
        other => panic!("not a div: {other:?}"),
    }
}

#[test]
fn a_node_knows_the_nodes_around_it_and_its_window() {
    let tree = tree_after(vec![]);
    let around: Vec<NodeId> = tree.ancestors(node(4)).collect();
    assert_eq!(around, [node(2), node(1)]);
    assert_eq!(tree.child_with(node(1), node(4)), Some(node(2)));
    assert_eq!(tree.child_with(node(1), node(2)), Some(node(2)));
    assert_eq!(tree.child_with(node(1), node(1)), None);
    assert_eq!(tree.child_with(node(2), node(3)), None);
    assert_eq!(tree.window_of(node(4)), Some(WindowId(1)));
    assert_eq!(tree.window_of(node(1)), Some(WindowId(1)));
    assert_eq!(tree.window_of(node(5)), None);
    assert_eq!(tree.window_of(node(99)), None);
}

#[test]
fn images_and_text_fields_can_have_styles_listeners_and_the_focus() {
    for id in [6, 7, 8] {
        let tree = tree_after(vec![
            style(id, vec![StyleProperty::Display(Display::Flex)]),
            listen(id, &[EventKind::Click]),
            focusability(id, Focusability::Focusable),
            focus(id),
            insert(1, 0, id),
        ]);
        assert!(tree.listens(node(id), EventKind::Click));
        assert!(tree.is_focusable(node(id)));
        assert_eq!(tree.window_of(node(id)), Some(WindowId(1)));
        let frame = tree.node(node(id)).and_then(Node::frame);
        assert_eq!(frame.map(|frame| frame.has_state), Some(true));
        assert_eq!(frame.map(|frame| frame.styles.base.len()), Some(1));
    }
}

#[test]
fn an_img_always_has_an_id_because_gpui_keeps_its_place_in_an_animation() {
    let tree = tree_after(vec![]);
    let has_state = |id| {
        tree.node(node(id))
            .and_then(Node::frame)
            .map(|frame| frame.has_state)
    };
    assert_eq!(has_state(6), Some(true));
    assert_eq!(has_state(7), Some(false), "an `Svg` has no animation");
}

#[test]
fn many_nodes_show_one_image_and_a_removed_image_is_a_task() {
    let mut tree = tree_after(vec![
        create(12, NodeKind::Img),
        show(6, 1),
        show(7, 2),
        show(12, 1),
    ]);
    let image_of = |tree: &RetainedTree, id| match tree.node(node(id)) {
        Some(Node::Img(img)) => img.image,
        Some(Node::Svg(svg)) => svg.image,
        other => panic!("not an image: {other:?}"),
    };
    assert_eq!(image_of(&tree, 6), image_of(&tree, 12));
    assert_eq!(image_of(&tree, 7), Some(ImageId(2)));

    let png = bytes(ImageFormat::Png, &[1, 2]);
    assert_eq!(tree.image(ImageId(1)), Some(&png));
    let removed = tree.apply_all(vec![remove_image(1)]);
    let expected = Changes {
        redraw: true,
        redraw_windows: None,
        tasks: vec![WindowTask::ReleaseImage {
            id: ImageId(1),
            source: png,
        }],
        fields: vec![],
    };
    assert_eq!(removed, Ok(expected));
    assert_eq!(tree.image(ImageId(1)), None);

    // An image that no node shows changes no window.
    let added = tree.apply_all(vec![add_image(9, ImageSource::Uri { uri: "a".into() })]);
    assert_eq!(added, Ok(Changes::default()));
}

#[test]
fn a_batch_says_what_it_did_with_the_text_fields_and_the_clipboard() {
    let mut tree = RetainedTree::default();
    let text = FieldText {
        revision: TextRevision(2),
        update: TextUpdate::Replace,
        text: "한글".to_owned(),
    };
    let read = RequestId(7);
    let changes = tree.apply_all(vec![
        create(1, NodeKind::TextField),
        create(2, NodeKind::Div),
        field_text(1, 2, TextUpdate::Replace, "한글"),
        Command::WriteClipboard {
            text: "copied".to_owned(),
        },
        Command::ReadClipboard { request: read },
    ]);
    let expected = Changes {
        redraw: true,
        redraw_windows: None,
        tasks: vec![
            WindowTask::WriteClipboard {
                text: "copied".to_owned(),
            },
            WindowTask::ReadClipboard { request: read },
        ],
        fields: vec![
            FieldChange::Created { id: node(1) },
            FieldChange::TextSet { id: node(1), text },
        ],
    };
    assert_eq!(changes, Ok(expected));
    assert!(tree.is_text_field(node(1)));
    assert!(!tree.is_text_field(node(2)));
    assert!(!tree.is_text_field(node(99)));
}

#[test]
fn the_rows_of_a_list_need_one_index_for_each_child_in_order() {
    let rows = |tree: &RetainedTree| match tree.node(node(9)) {
        Some(Node::VirtualList(list)) => list
            .rows
            .indexes
            .iter()
            .map(|index| index.value())
            .collect::<Vec<_>>(),
        other => panic!("not a list: {other:?}"),
    };
    let setup = vec![
        create(10, NodeKind::Div),
        create(11, NodeKind::Div),
        insert(9, 0, 10),
        insert(9, 1, 11),
        set_rows(9, 100, &[3, 99]),
    ];
    let mut tree = tree_after(setup);
    assert_eq!(rows(&tree), [3, 99]);

    for wrong in [&[3][..], &[3, 3], &[4, 3], &[3, 100], &[1, 2, 3]] {
        assert_eq!(
            tree.apply_all(vec![set_rows(9, 100, wrong)]),
            Err(TreeError::WrongRows { id: node(9) }),
            "{wrong:?}"
        );
        assert_eq!(rows(&tree), [3, 99]);
    }

    // After a change of the children, the indexes do not fit any more.
    for change in [move_child(9, 0, 1), remove_child(9, 10), insert(9, 0, 10)] {
        let changes = tree.apply_all(vec![change]).expect("the change is valid");
        assert!(changes.redraw);
        assert!(rows(&tree).is_empty());
        let size = children(&tree, 9).len() as u32;
        let all: Vec<u32> = (0..size).collect();
        assert_eq!(
            tree.apply_all(vec![set_rows(9, 100, &all)])
                .map(|all| all.redraw),
            Ok(true)
        );
        assert_eq!(rows(&tree), all);
    }
}

#[test]
fn a_list_always_scrolls_up_and_down_and_has_an_id() {
    let tree = tree_after(vec![]);
    let list = tree.node(node(9)).and_then(Node::frame);
    let list = list.expect("the list has a frame");
    assert!(list.has_state);
    assert_eq!(list.scroll_axes(), ScrollAxes { x: false, y: true });
}

#[test]
fn a_node_listens_only_to_its_events() {
    let tree = tree_after(vec![listen(2, &[EventKind::MouseMove])]);
    assert!(tree.listens(node(2), EventKind::MouseMove));
    assert!(!tree.listens(node(2), EventKind::Click));
    assert!(!tree.listens(node(1), EventKind::MouseMove));
    assert!(!tree.listens(node(3), EventKind::MouseMove), "a text");
    assert!(!tree.listens(node(99), EventKind::MouseMove), "no node");
}

#[test]
fn a_batch_that_does_not_decode_or_has_an_unknown_message_changes_nothing() {
    let before = tree_after(vec![]);
    let mut tree = before.clone();
    let mut skipped = encode_commands(&[]);
    skipped[8] = 1;
    skipped.extend([0xff, 0x7f, 0, 0, 0, 0]);

    assert!(matches!(
        tree.apply_batch(&[]),
        Err(BatchError::NotDecoded(ProtocolError::CutOff { .. }))
    ));
    assert_eq!(
        tree.apply_batch(&skipped),
        Err(BatchError::UnknownMessages(vec![0x7fff]))
    );
    assert_eq!(tree, before);
}

#[test]
fn insert_and_move_put_the_child_at_the_index() {
    for (at, expected) in [(0, [5, 2, 3]), (1, [2, 5, 3]), (2, [2, 3, 5])] {
        assert_eq!(children(&tree_after(vec![insert(1, at, 5)]), 1), expected);
    }
    for (from, to, expected) in [
        (0, 2, [3, 5, 2]),
        (2, 0, [5, 2, 3]),
        (0, 1, [3, 2, 5]),
        (1, 1, [2, 3, 5]),
    ] {
        let tree = tree_after(vec![insert(1, 2, 5), move_child(1, from, to)]);
        assert_eq!(children(&tree, 1), expected);
    }
}

#[test]
fn remove_child_keeps_the_node_and_remove_node_removes_all_below_it() {
    let tree = tree_after(vec![remove_child(1, 2)]);
    assert_eq!(children(&tree, 1), [3]);
    assert_eq!(children(&tree, 2), [4]);

    let tree = tree_after(vec![remove_child(1, 2), remove(2)]);
    assert_eq!(tree.node(node(2)), None);
    assert_eq!(tree.node(node(4)), None);
    assert_eq!(tree.nodes.len(), 8);
    assert_eq!(tree.parents.len(), 1);
}

#[test]
fn a_batch_says_what_changed() {
    let mut tree = RetainedTree::default();
    let opened = tree.apply_all(setup()).expect("the setup is valid");
    assert_eq!(opened.tasks, [WindowTask::Open { id: WindowId(1) }]);

    let changes = tree
        .apply_all(vec![title(1, "a"), Command::Quit, close(1)])
        .expect("the commands are valid");
    assert_eq!(
        changes,
        Changes {
            redraw: false,
            redraw_windows: None,
            tasks: vec![
                WindowTask::SetTitle {
                    id: WindowId(1),
                    title: "a".to_owned()
                },
                WindowTask::Quit,
                WindowTask::Close { id: WindowId(1) },
            ],
            fields: vec![],
        }
    );
    assert!(tree.has_quit());
    for command in [
        text(3, "a"),
        style(1, vec![]),
        clear(1, vec![]),
        listen(1, &[]),
        focusability(1, Focusability::Focusable),
        insert(1, 0, 5),
        move_child(1, 0, 1),
        remove_child(1, 5),
        field_text(8, 0, TextUpdate::Correct, "a"),
        placeholder(8, "a"),
    ] {
        let changes = tree.apply_all(vec![command.clone()]);
        assert_eq!(
            changes.map(|changes| changes.redraw),
            Ok(true),
            "{command:?}"
        );
    }
}

#[test]
fn a_deep_tree_does_not_overflow_the_stack() {
    const DEPTH: u64 = 100_000;
    let mut commands = vec![create(1, NodeKind::Div)];
    for id in 2..=DEPTH {
        commands.push(create(id, NodeKind::Div));
        commands.push(insert(id - 1, 0, id));
    }
    let mut tree = RetainedTree::default();
    tree.apply_all(commands).expect("the commands are valid");
    assert_eq!(
        tree.apply_all(vec![insert(DEPTH, 0, 1)]),
        Err(TreeError::Cycle {
            parent: node(DEPTH),
            child: node(1)
        })
    );
    tree.apply_all(vec![remove(1)]).expect("the root is free");
    assert_eq!(tree, RetainedTree::default());
}

#[test]
fn many_children_in_one_batch_copy_no_node_again_and_again() {
    let mut commands = vec![];
    for id in 100..20_100 {
        commands.push(create(id, NodeKind::Text));
        commands.push(insert(1, 0, id));
    }
    let start = std::time::Instant::now();
    assert_eq!(children(&tree_after(commands), 1).len(), 20_002);
    assert!(start.elapsed() < std::time::Duration::from_secs(5));
}

fn any_state() -> impl Strategy<Value = StyleState> {
    prop::sample::select(StyleState::ALL)
}

fn any_name() -> impl Strategy<Value = StylePropertyName> {
    prop::sample::select(StylePropertyName::ALL)
}

/// The IDs are from a small range, so that many commands are valid.
fn any_tree_command() -> impl Strategy<Value = Command> {
    let id = || 1_u64..7;
    let image = || 1_u64..4;
    let at = || 0_u32..4;
    prop_oneof![
        (id(), prop::sample::select(NodeKind::ALL)).prop_map(|(id, kind)| create(id, kind)),
        (id(), image()).prop_map(|(id, image)| show(id, image)),
        (id(), any::<ImageStyle>()).prop_map(|(id, style)| Command::SetImageStyle {
            id: node(id),
            style
        }),
        (image(), any::<bool>()).prop_map(|(id, is_svg)| add_image(
            id,
            if is_svg {
                bytes(ImageFormat::Svg, &[1])
            } else {
                bytes(ImageFormat::Png, &[2])
            }
        )),
        (
            id(),
            0_u64..3,
            prop::sample::select(TextUpdate::ALL),
            "[a-c]{0,3}"
        )
            .prop_map(|(id, revision, update, text)| field_text(id, revision, update, &text)),
        (id(), "[a-c]{0,3}").prop_map(|(id, text)| placeholder(id, &text)),
        Just(Command::WriteClipboard {
            text: "random".to_owned()
        }),
        Just(Command::ReadClipboard {
            request: RequestId(1)
        }),
        image().prop_map(remove_image),
        (id(), 0_u32..5, vec(0_u32..5, 0..4))
            .prop_map(|(id, count, indexes)| set_rows(id, count, &indexes)),
        id().prop_map(remove),
        (id(), at(), id()).prop_map(|(parent, at, child)| insert(parent, at, child)),
        (id(), at(), at()).prop_map(|(parent, from, to)| move_child(parent, from, to)),
        (id(), id()).prop_map(|(parent, child)| remove_child(parent, child)),
        (id(), any_state(), vec(any_style_property(), 0..4))
            .prop_map(|(id, state, all)| style_in(id, state, all)),
        (id(), any_state(), vec(any_name(), 0..10))
            .prop_map(|(id, state, names)| clear_in(id, state, names)),
        (id(), any::<Listeners>()).prop_map(|(id, events)| Command::SetListeners {
            id: node(id),
            events
        }),
        (id(), any::<Focusability>()).prop_map(|(id, value)| focusability(id, value)),
        (id(), vec(prop::sample::select(vec!["a", "b"]), 0..3))
            .prop_map(|(id, actions)| set_actions(id, &actions)),
        (id(), any::<Layer>()).prop_map(|(id, layer)| set_layer(id, layer)),
        (
            id(),
            any::<bool>(),
            vec(prop::sample::select(vec!["a", "b"]), 0..3)
        )
            .prop_map(|(id, drags, drops)| set_drag_drop(id, drags.then_some("a"), &drops)),
        (id(), vec(any::<Paint>(), 0..3)).prop_map(|(id, paints)| Command::SetDrawing {
            id: node(id),
            paints
        }),
        (id(), any::<Option<Transition>>())
            .prop_map(|(id, transition)| set_transition(id, transition)),
        (id(), any::<Option<Animation>>()).prop_map(|(id, animation)| set_animation(id, animation)),
        vec(prop::sample::select(vec![("a", "a"), ("b", "b")]), 0..3)
            .prop_map(|bindings| bind(&bindings)),
        vec(prop::sample::select(vec![("a", "a"), ("b", "b")]), 0..3)
            .prop_map(|menus| set_menus(&menus)),
        Just(choose_files(1)),
        Just(choose_save_path(1)),
        id().prop_map(focus),
        (1_u64..3, id()).prop_map(|(window, root)| open(window, root)),
        (1_u64..3).prop_map(close),
        Just(ask("random")),
        Just(Command::ClearCloseQuestion),
        Just(Command::AskBeforeQuit),
    ]
}

proptest! {
    #[test]
    fn random_batches_keep_the_tree_correct(
        batches in vec(vec(any_tree_command(), 1..4), 0..40)
    ) {
        let mut tree = RetainedTree::default();
        for batch in batches {
            let before = tree.clone();
            if tree.apply_all(batch).is_err() {
                prop_assert_eq!(&tree, &before);
            }
        }

        let mut below = 0;
        for (id, node) in &tree.nodes {
            for child in node.children() {
                prop_assert_eq!(tree.parents.get(child), Some(id));
                prop_assert!(tree.nodes.contains_key(child));
                below += 1;
            }
        }
        prop_assert_eq!(below, tree.parents.len());

        let mut copy = RetainedTree::default();
        copy.apply_all(tree.to_commands()).expect("the commands of a tree are valid");
        // The copy does not know which nodes had state in GPUI before.
        prop_assert_eq!(copy.to_commands(), tree.to_commands());
    }

    #[test]
    fn random_bytes_never_make_the_tree_panic(bytes in vec(any::<u8>(), 0..64)) {
        prop_assert!(RetainedTree::default().apply_batch(&bytes).is_err());
    }
}

fn fixture_cases() -> Vec<(&'static str, Vec<Vec<u8>>)> {
    let encoded = |batches: Vec<Vec<Command>>| -> Vec<Vec<u8>> {
        std::iter::once(setup())
            .chain(batches)
            .map(|commands| encode_commands(&commands))
            .collect()
    };
    let color = |red| Color {
        red,
        green: 2,
        blue: 3,
        alpha: 4,
    };
    let mut unknown = encode_commands(&[]);
    unknown[8] = 1;
    unknown.extend([0xff, 0x7f, 0, 0, 0, 0]);
    let mut undo = commands_to_undo();
    undo.push(remove(99));

    vec![
        (
            "errors",
            encoded(
                error_cases()
                    .into_iter()
                    .map(|(command, _)| vec![command])
                    .collect(),
            ),
        ),
        ("undo", encoded(vec![undo, commands_to_undo()])),
        (
            "children",
            encoded(vec![
                vec![insert(1, 1, 5)],
                vec![move_child(1, 0, 2)],
                vec![move_child(1, 2, 0)],
                vec![move_child(1, 1, 1)],
                vec![remove_child(1, 2), insert(5, 0, 2)],
                vec![remove_child(1, 5), remove(5)],
            ]),
        ),
        (
            "content",
            encoded(vec![
                vec![
                    style(
                        1,
                        vec![
                            StyleProperty::TextColor(color(1)),
                            StyleProperty::Display(Display::Flex),
                            StyleProperty::FlexDirection(FlexDirection::Column),
                        ],
                    ),
                    text(3, "é 한글 😀"),
                    listen(1, &[EventKind::Click]),
                ],
                vec![style(
                    1,
                    vec![
                        StyleProperty::TextColor(color(5)),
                        StyleProperty::TextColor(color(6)),
                    ],
                )],
                vec![
                    clear(
                        1,
                        vec![StylePropertyName::Display, StylePropertyName::Width],
                    ),
                    text(3, ""),
                    listen(1, &[]),
                ],
            ]),
        ),
        (
            "states",
            encoded(vec![
                vec![
                    style_in(
                        1,
                        StyleState::Active,
                        vec![StyleProperty::Background(color(1))],
                    ),
                    style_in(
                        1,
                        StyleState::Hover,
                        vec![
                            StyleProperty::Background(color(2)),
                            StyleProperty::Display(Display::Flex),
                        ],
                    ),
                    style(2, vec![StyleProperty::OverflowY(Overflow::Scroll)]),
                    listen(1, EventKind::ALL),
                ],
                // The other states keep their properties.
                vec![
                    clear_in(1, StyleState::Hover, vec![StylePropertyName::Background]),
                    style(1, vec![StyleProperty::Background(color(3))]),
                    listen(1, &[EventKind::Hover, EventKind::Scroll]),
                ],
                vec![
                    clear_in(1, StyleState::Hover, vec![StylePropertyName::Display]),
                    clear_in(1, StyleState::Active, StylePropertyName::ALL.to_vec()),
                ],
                vec![style_in(3, StyleState::Hover, vec![])],
                vec![clear_in(99, StyleState::Active, vec![])],
            ]),
        ),
        (
            "focus",
            encoded(vec![
                StyleState::ALL
                    .iter()
                    .map(|&state| style_in(1, state, vec![StyleProperty::Background(color(1))]))
                    .chain([
                        focusability(1, Focusability::TabStop { index: -2 }),
                        focus(1),
                    ])
                    .collect(),
                vec![
                    clear_in(1, StyleState::Focus, vec![StylePropertyName::Background]),
                    focusability(4, Focusability::Focusable),
                    focus(4),
                ],
                vec![focusability(1, Focusability::NotFocusable), focus(4)],
                vec![focusability(4, Focusability::NotFocusable), focus(4)],
            ]),
        ),
        (
            "windows",
            encoded(vec![
                vec![open(2, 5), title(1, "new")],
                vec![Command::BringWindowToFront { id: WindowId(2) }],
                vec![Command::BringWindowToFront { id: WindowId(3) }],
                vec![close(1), remove(1)],
                vec![create(u64::MAX, NodeKind::Div), open(u64::MAX, u64::MAX)],
                vec![Command::Quit],
                vec![Command::Quit, text(5, "a")],
            ]),
        ),
        (
            "close-question",
            encoded(vec![
                vec![ask("a")],
                vec![Command::AskBeforeQuit, ask("b")],
                vec![Command::ClearCloseQuestion, remove(99)],
                vec![Command::ClearCloseQuestion],
                vec![Command::ClearCloseQuestion, Command::AskBeforeQuit],
            ]),
        ),
        (
            "images",
            encoded(vec![
                vec![show(6, 1), show(7, 2), insert(1, 0, 6), insert(1, 1, 7)],
                vec![
                    style(6, vec![StyleProperty::Display(Display::Flex)]),
                    style_in(
                        7,
                        StyleState::Hover,
                        vec![StyleProperty::TextColor(color(1))],
                    ),
                    listen(6, &[EventKind::Click]),
                    focusability(7, Focusability::Focusable),
                    focus(7),
                    image_style(6, ObjectFit::Cover),
                ],
                // Both kinds of nodes can show an SVG.
                vec![show(6, 2), remove_image(1)],
                vec![
                    add_image(
                        1,
                        ImageSource::Uri {
                            uri: "https://example.com/a.png".into(),
                        },
                    ),
                    show(6, 1),
                ],
                vec![show(7, 1)],
                // The nodes have an image that is gone, until an image with the same ID comes.
                vec![remove_image(1), remove_image(2)],
                vec![add_image(1, bytes(ImageFormat::Gif, &[]))],
                vec![remove_child(1, 6), remove(6), remove_image(1)],
            ]),
        ),
        (
            "text-fields",
            encoded(vec![
                vec![
                    insert(1, 0, 8),
                    field_text(8, 0, TextUpdate::Correct, "é 한글 😀"),
                    placeholder(8, "이름"),
                    style(8, vec![StyleProperty::Background(color(1))]),
                    listen(8, &[EventKind::KeyDown]),
                    focusability(8, Focusability::TabStop { index: 0 }),
                    focus(8),
                ],
                // The tree keeps each text. The shim compares the revision with what a person typed.
                vec![field_text(8, u64::MAX, TextUpdate::Replace, "")],
                vec![
                    field_text(8, 1, TextUpdate::Correct, "older"),
                    placeholder(8, ""),
                ],
                vec![
                    Command::WriteClipboard {
                        text: "copied".to_owned(),
                    },
                    Command::ReadClipboard {
                        request: RequestId(1),
                    },
                ],
                vec![remove_child(1, 8), remove(8)],
                vec![field_text(8, 1, TextUpdate::Correct, "gone")],
            ]),
        ),
        (
            "menus-and-dialogs",
            encoded(vec![
                vec![
                    set_actions(1, &["save"]),
                    bind(&[("s", "save")]),
                    set_menus(&[("파일", "save"), ("Edit", "find")]),
                ],
                vec![choose_files(1), choose_save_path(2)],
                // A batch with an error changes nothing.
                vec![set_menus(&[]), bind(&[]), remove(99)],
                vec![set_menus(&[])],
            ]),
        ),
        (
            "virtual-lists",
            encoded(vec![
                vec![
                    insert(1, 0, 9),
                    style(9, vec![StyleProperty::Background(color(1))]),
                    listen(9, &[EventKind::Scroll]),
                    focusability(9, Focusability::TabStop { index: 0 }),
                    set_rows(9, 100_000, &[]),
                ],
                vec![
                    create(10, NodeKind::Text),
                    text(10, "row 0"),
                    insert(9, 0, 10),
                    create(11, NodeKind::Div),
                    insert(9, 1, 11),
                    set_rows(9, 100_000, &[0, 99_999]),
                ],
                // The children have no index until the next `SetRows`.
                vec![move_child(9, 0, 1)],
                vec![set_rows(9, 3, &[1, 2])],
                vec![set_rows(9, 3, &[2, 1])],
                vec![set_rows(9, 2, &[1, 2])],
                vec![set_rows(9, 3, &[1])],
                vec![insert(4, 0, 1)],
                vec![remove_child(9, 10), remove(10)],
                vec![remove_child(1, 9), remove(9)],
            ]),
        ),
        (
            "actions",
            encoded(vec![
                vec![
                    set_actions(1, &["save", "검색"]),
                    set_actions(4, &["save"]),
                    set_actions(8, &["save"]),
                    set_actions(9, &["save"]),
                    bind(&[("s", "save"), ("f", "검색")]),
                ],
                vec![set_actions(1, &["save"]), bind(&[("s", "save")])],
                vec![set_actions(4, &["other"]), bind(&[]), remove(99)],
                vec![set_actions(1, &[]), bind(&[]), Command::Quit],
                vec![bind(&[("s", "save")])],
            ]),
        ),
        (
            "layers",
            encoded(vec![
                vec![
                    set_layer(5, Layer::Popup { placement: below() }),
                    insert(1, 1, 5),
                    listen(5, &[EventKind::Dismiss]),
                ],
                vec![set_layer(
                    5,
                    Layer::Menu {
                        placement: Placement::At {
                            position: Position {
                                x: Pixels::ZERO,
                                y: Pixels::ZERO,
                            },
                        },
                    },
                )],
                vec![set_layer(4, Layer::Tooltip), set_layer(5, Layer::InLayout)],
                vec![set_layer(4, Layer::InLayout), set_layer(6, Layer::Tooltip)],
                vec![remove_child(1, 5), remove(5)],
                vec![set_layer(5, Layer::Tooltip)],
            ]),
        ),
        (
            "motions",
            encoded(vec![
                vec![
                    set_transition(4, a_transition(200)),
                    set_animation(4, an_animation(300)),
                    set_transition(6, a_transition(0)),
                    set_animation(7, an_animation(300)),
                    set_transition(8, a_transition(200)),
                    set_animation(9, an_animation(300)),
                ],
                vec![
                    set_transition(4, a_transition(500)),
                    set_animation(4, an_animation(0)),
                ],
                vec![set_transition(4, None), set_animation(7, None)],
                vec![set_animation(4, None), set_animation(3, an_animation(1))],
                vec![set_animation(4, None), remove_child(1, 9), remove(9)],
            ]),
        ),
        (
            "drawings",
            encoded(vec![
                vec![
                    set_drawing(13, &["a", "검색"]),
                    insert(1, 0, 13),
                    listen(13, &[EventKind::Click]),
                ],
                vec![set_drawing(13, &["a"])],
                vec![set_drawing(13, &[]), set_drawing(1, &["a"])],
                vec![set_drawing(13, &[])],
                vec![remove_child(1, 13), remove(13)],
            ]),
        ),
        (
            "drag-drop",
            encoded(vec![
                vec![
                    set_drag_drop(4, Some("card"), &[]),
                    set_drag_drop(2, None, &["card", "파일"]),
                    set_drag_drop(7, Some("card"), &["card"]),
                    style_in(
                        2,
                        StyleState::DragOver,
                        vec![StyleProperty::Display(Display::Flex)],
                    ),
                ],
                vec![
                    set_drag_drop(4, None, &["card"]),
                    set_drag_drop(2, None, &[]),
                ],
                vec![set_drag_drop(4, None, &[]), set_drag_drop(3, None, &[])],
                vec![set_drag_drop(4, None, &[])],
            ]),
        ),
        ("not-decoded", vec![vec![], unknown]),
    ]
}

fn to_hex(bytes: &[u8]) -> String {
    bytes
        .chunks(32)
        .map(|line| {
            let line: Vec<String> = line.iter().map(|byte| format!("{byte:02x}")).collect();
            line.join(" ") + "\n"
        })
        .collect()
}

fn fixture_content(batches: &[Vec<u8>]) -> String {
    let mut tree = RetainedTree::default();
    batches
        .iter()
        .map(|batch| {
            let error = match tree.apply_batch(batch) {
                Ok(_) => String::new(),
                Err(error) => format!("# error {error}\n"),
            };
            let after = to_hex(&encode_commands(&tree.to_commands()));
            format!("# batch\n{}{error}# tree\n{after}", to_hex(batch))
        })
        .collect()
}

#[test]
fn the_tree_agrees_with_the_files() {
    let directory = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../protocol-fixtures/trees");
    let cases = fixture_cases();
    if std::env::var("GPUI4S_WRITE_FIXTURES").is_ok_and(|value| value == "1") {
        fs::create_dir_all(&directory).expect("the fixture folder must be writable");
        for (name, batches) in &cases {
            fs::write(
                directory.join(format!("{name}.txt")),
                fixture_content(batches),
            )
            .expect("the fixture file must be writable");
        }
    }

    let expected: BTreeSet<String> = cases
        .iter()
        .map(|(name, _)| format!("{name}.txt"))
        .collect();
    let found: BTreeSet<String> = fs::read_dir(&directory)
        .expect("the fixture folder must be readable")
        .map(|entry| entry.expect("the entry must be readable").file_name())
        .map(|name| name.to_string_lossy().into_owned())
        .collect();
    assert_eq!(found, expected, "each file must have a case");
    for (name, batches) in &cases {
        let content = fs::read_to_string(directory.join(format!("{name}.txt")))
            .expect("the fixture file must be readable");
        assert_eq!(content, fixture_content(batches), "trees/{name}.txt");
    }
}
