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
    Color, Display, EventKind, FlexDirection, Pixels, StylePropertyName, encode_commands,
};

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

fn open(window: u64, root: u64) -> Command {
    Command::OpenWindow {
        id: WindowId(window),
        options: WindowOptions {
            title: "title".to_owned(),
            width: Pixels::new(10.0).expect("valid pixels"),
            height: Pixels::new(20.0).expect("valid pixels"),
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
/// has no parent. The window 1 shows 1. `ReferenceTreeSpec` has the same tree.
fn setup() -> Vec<Command> {
    vec![
        create(1, NodeKind::Div),
        create(2, NodeKind::Div),
        create(3, NodeKind::Text),
        create(4, NodeKind::Div),
        create(5, NodeKind::Div),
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
        Some(Node::Div(div)) => div.children.iter().map(|child| child.0).collect(),
        Some(Node::Text(_)) | None => Vec::new(),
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
        Some(Node::Div(div)) => div.tracks_clicks,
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
        tasks: vec![WindowTask::Focus { id: node(4) }],
    };
    assert_eq!(tree.apply_all(vec![focus(4)]), Ok(expected));
    assert!(tree.is_focusable(node(4)));
    assert!(!tree.is_focusable(node(3)), "a text");

    tree.apply_all(vec![focusability(4, Focusability::NotFocusable)])
        .expect("valid");
    assert!(!tree.is_focusable(node(4)));
    match tree.node(node(4)) {
        Some(Node::Div(div)) => assert!(div.has_state, "it keeps its ID"),
        other => panic!("not a div: {other:?}"),
    }
}

#[test]
fn a_node_knows_the_nodes_around_it_and_its_window() {
    let tree = tree_after(vec![]);
    let around: Vec<NodeId> = tree.ancestors(node(4)).collect();
    assert_eq!(around, [node(2), node(1)]);
    assert_eq!(tree.window_of(node(4)), Some(WindowId(1)));
    assert_eq!(tree.window_of(node(1)), Some(WindowId(1)));
    assert_eq!(tree.window_of(node(5)), None);
    assert_eq!(tree.window_of(node(99)), None);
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
    assert_eq!(tree.nodes.len(), 3);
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
            tasks: vec![
                WindowTask::SetTitle {
                    id: WindowId(1),
                    title: "a".to_owned()
                },
                WindowTask::Quit,
                WindowTask::Close { id: WindowId(1) },
            ]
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
    let at = || 0_u32..4;
    prop_oneof![
        (id(), any::<bool>()).prop_map(|(id, is_div)| create(
            id,
            if is_div {
                NodeKind::Div
            } else {
                NodeKind::Text
            }
        )),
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
            if let Node::Div(div) = node {
                for child in &div.children {
                    prop_assert_eq!(tree.parents.get(child), Some(id));
                    prop_assert!(tree.nodes.contains_key(child));
                    below += 1;
                }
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
