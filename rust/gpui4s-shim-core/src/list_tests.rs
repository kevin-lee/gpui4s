//! A virtual list in a test window: which rows Scala makes, what shows, and which rows keep their
//! state.

use std::collections::BTreeSet;

use gpui::{MouseButton, ScrollDelta, point, px};

use super::*;
use crate::protocol::{FlexFactor, Focusability, RowCount, RowIndex, TextRevision, TextUpdate};

const LIST: NodeId = NodeId(2);
const ROWS: u32 = 100_000;

/// The nodes of a row: a `Div` with a text and a text field.
fn row(index: u32) -> u64 {
    1_000_000 + u64::from(index)
}

fn label(index: u32) -> u64 {
    2_000_000 + u64::from(index)
}

fn field(index: u32) -> u64 {
    3_000_000 + u64::from(index)
}

fn index_of(row: NodeId) -> u32 {
    (row.0 - 1_000_000) as u32
}

fn focus(id: u64) -> Command {
    Command::FocusNode { id: NodeId(id) }
}

fn set_rows(count: u32, height: f32, held: &BTreeSet<u32>) -> Command {
    Command::SetRows {
        id: LIST,
        count: RowCount::new(count).expect("a valid count"),
        height: AbsoluteLength::InPixels(pixels(height)),
        indexes: (held.iter())
            .map(|index| RowIndex::new(*index).expect("a valid index"))
            .collect(),
    }
}

fn make_row(index: u32, at: u32) -> Vec<Command> {
    vec![
        create(row(index), NodeKind::Div),
        style(row(index), vec![StyleProperty::Display(Display::Flex)]),
        listen(row(index)),
        create(label(index), NodeKind::Text),
        text(label(index), &format!("row {index}")),
        insert(row(index), 0, label(index)),
        create(field(index), NodeKind::TextField),
        style(field(index), vec![StyleProperty::Width(length(50.0))]),
        listen_to(field(index), &[EventKind::Focus, EventKind::KeyDown]),
        Command::SetFocusability {
            id: NodeId(field(index)),
            focusability: Focusability::TabStop { index: 0 },
        },
        insert(row(index), 1, field(index)),
        insert(LIST.0, at, row(index)),
    ]
}

/// Plays the part of the Scala runtime: it makes the rows of the request, keeps the ones that the shim
/// names, and removes all other ones.
#[derive(Default)]
struct Rows {
    held: RefCell<BTreeSet<u32>>,
    made: Cell<usize>,
}

impl Rows {
    fn answer(&self, request: &Event) -> Vec<Command> {
        let Event::RowsNeeded {
            first, count, keep, ..
        } = request
        else {
            panic!("not a request for rows: {request:?}")
        };
        let mut held = self.held.borrow_mut();
        let range = first.value()..first.value() + count.value();
        let next: BTreeSet<u32> = range.chain(keep.iter().map(|id| index_of(*id))).collect();
        let mut commands = Vec::new();
        for old in held.difference(&next) {
            commands.push(Command::RemoveChild {
                parent: LIST,
                child: NodeId(row(*old)),
            });
            commands.push(Command::RemoveNode {
                id: NodeId(row(*old)),
            });
        }
        for (at, index) in (0..).zip(&next) {
            if !held.contains(index) {
                self.made.set(self.made.get() + 1);
                commands.extend(make_row(*index, at));
            }
        }
        commands.push(set_rows(ROWS, 20.0, &next));
        *held = next;
        commands
    }

    fn held(&self) -> Vec<u32> {
        self.held.borrow().iter().copied().collect()
    }
}

/// The window 1 shows 1, a column with the list 2 of 200 x 100 pixels and the box 3. Each row has a height
/// of 20 pixels, so the view has 5 rows.
fn list_app() -> (Scala, TestApp, Rc<Rows>) {
    let config = vec![
        create(1, NodeKind::Div),
        style(
            1,
            vec![
                StyleProperty::Display(Display::Flex),
                StyleProperty::FlexDirection(FlexDirection::Column),
            ],
        ),
        create(2, NodeKind::VirtualList),
        style(
            2,
            vec![
                StyleProperty::Width(length(200.0)),
                StyleProperty::Height(length(100.0)),
                // A line of text is lower than a row.
                StyleProperty::TextSize(AbsoluteLength::InPixels(pixels(10.0))),
                StyleProperty::FlexShrink(FlexFactor::new(0.0).expect("valid")),
            ],
        ),
        set_rows(ROWS, 20.0, &BTreeSet::new()),
        create(3, NodeKind::Div),
        style(3, vec![StyleProperty::Height(length(50.0))]),
        Command::SetFocusability {
            id: NodeId(3),
            focusability: Focusability::Focusable,
        },
        insert(1, 0, 2),
        insert(1, 1, 3),
        open(1, 1),
    ];
    let rows = Rc::new(Rows::default());
    let scala = Scala::with_rows(&config, no_reaction, {
        let rows = rows.clone();
        move |request| rows.answer(request)
    });
    let app = TestApp::launch(&scala.shim);
    (scala, app, rows)
}

/// The numbers of the rows whose text shows.
fn shown(scala: &Scala) -> Vec<u32> {
    (scala.shim.drawn_texts().iter())
        .filter_map(|text| text.strip_prefix("row ")?.parse().ok())
        .collect()
}

fn scroll_rows(app: &mut TestApp, rows: f32) {
    assert!(app.scroll(LIST, ScrollDelta::Pixels(point(px(0.0), px(-20.0 * rows)))));
}

#[test]
fn scala_makes_only_the_rows_near_the_view_of_a_long_list() {
    let (scala, mut app, rows) = list_app();
    assert_eq!(shown(&scala), [0, 1, 2, 3, 4]);
    assert_eq!(rows.held(), (0..15).collect::<Vec<_>>());
    assert_eq!(scala.requests.borrow().len(), 1);

    // The frame of the scroll shows the new rows already.
    scroll_rows(&mut app, 50_000.5);
    assert_eq!(
        shown(&scala),
        [50_000, 50_001, 50_002, 50_003, 50_004, 50_005]
    );
    assert_eq!(rows.held(), (49_990..50_016).collect::<Vec<_>>());

    scroll_rows(&mut app, 100_000.0);
    assert_eq!(shown(&scala), (99_995..ROWS).collect::<Vec<_>>());
    assert_eq!(rows.held(), (99_985..ROWS).collect::<Vec<_>>());
    assert_eq!(rows.made.get(), 15 + 26 + 15);
    assert_eq!(scala.requests.borrow().len(), 3);
    app.end();
}

#[test]
fn a_small_scroll_needs_no_request_and_an_answer_draws_no_second_frame() {
    let (scala, mut app, rows) = list_app();
    for first in 1..=10 {
        scroll_rows(&mut app, 1.0);
        assert_eq!(shown(&scala), (first..first + 5).collect::<Vec<_>>());
    }
    assert_eq!(scala.requests.borrow().len(), 1);

    let frames = Rc::new(Cell::new(0));
    app.update({
        let frames = frames.clone();
        |cx| {
            let window = cx.windows()[0];
            let view = window.downcast::<RootView>().expect("the root view");
            let view = view.entity(cx).expect("the window is open");
            cx.observe(&view, move |_, _| frames.set(frames.get() + 1))
                .detach();
        }
    });
    scroll_rows(&mut app, 1.0);
    assert_eq!(scala.requests.borrow().len(), 2);
    assert_eq!(rows.held(), (1..26).collect::<Vec<_>>());
    // Only the scroll asked for a frame.
    assert_eq!(frames.get(), 1);
    app.end();
}

#[test]
fn a_click_reaches_the_row_below_the_mouse_after_a_scroll() {
    let (scala, mut app, _rows) = list_app();
    scroll_rows(&mut app, 777.0);
    scala.forget();
    app.click_at(5.0, 50.0);
    assert_eq!(scala.clicks(), [NodeId(row(779))]);
    app.end();
}

#[test]
fn a_used_row_keeps_its_field_and_each_other_row_loses_its_nodes() {
    let (scala, mut app, rows) = list_app();
    send(&scala, &app, &[focus(field(2))]);
    app.type_text("abc");
    app.key("left");

    scroll_rows(&mut app, 500.0);
    let near = |first: u32| [2].into_iter().chain(first..first + 25).collect::<Vec<_>>();
    assert_eq!(rows.held(), near(490));
    // The row is outside the view, and it still gets the keys.
    app.type_text("x");
    let state = |index| scala.shim.field_state(NodeId(field(index)));
    assert_eq!(
        state(2).map(|field| (field.text, field.head)),
        Some(("abxc".to_owned(), 3))
    );
    assert_eq!(state(3), None);

    // Without the focus, the row stays too, because a person used its field.
    send(&scala, &app, &[focus(3)]);
    scroll_rows(&mut app, 500.0);
    assert_eq!(rows.held(), near(990));
    scroll_rows(&mut app, -1000.0);
    send(&scala, &app, &[focus(field(2))]);
    app.key("cmd-z");
    assert_eq!(state(2).map(|field| field.text), Some("abc".to_owned()));
    app.end();
}

#[test]
fn scala_knows_a_used_row_before_the_row_leaves_the_view() {
    let (scala, app, _rows) = list_app();
    send(&scala, &app, &[focus(field(4))]);
    let last = scala.requests.borrow().last().cloned();
    assert_eq!(
        last,
        Some(Event::RowsNeeded {
            node: LIST,
            first: RowIndex::new(0).expect("valid"),
            count: RowCount::new(15).expect("valid"),
            keep: vec![NodeId(row(4))],
        })
    );
    let requests = scala.requests.borrow().len();
    app.type_text("abc");
    assert_eq!(scala.requests.borrow().len(), requests);
    app.end();
}

#[test]
fn unfinished_text_outside_the_view_continues_and_ends_with_the_focus() {
    let (scala, mut app, _rows) = list_app();
    send(&scala, &app, &[focus(field(1))]);
    assert!(app.compose("하"));
    scroll_rows(&mut app, 300.0);
    assert!(app.compose("한"));
    let state = || {
        scala
            .shim
            .field_state(NodeId(field(1)))
            .expect("the row stays")
    };
    assert_eq!(
        (state().text, state().marked),
        ("한".to_owned(), "한".to_owned())
    );
    // The text of the model waits for the end of the unfinished text.
    let model = Command::SetFieldText {
        id: NodeId(field(1)),
        revision: TextRevision(2),
        update: TextUpdate::Correct,
        text: "한!".to_owned(),
    };
    send(&scala, &app, &[model]);
    assert_eq!(state().text, "한");

    send(&scala, &app, &[focus(3)]);
    assert_eq!(
        (state().text, state().marked),
        ("한!".to_owned(), String::new())
    );
    app.end();
}

#[test]
fn tab_goes_through_the_rows_and_scrolls_them_into_view() {
    let (scala, app, rows) = list_app();
    send(&scala, &app, &[focus(field(0))]);
    scala.forget();
    for _ in 0..40 {
        app.key_down("tab", false);
    }
    assert_eq!(scala.shim.drawn_focus(), Some(NodeId(field(40))));
    // The field comes into view, and its row is a little higher.
    assert_eq!(shown(&scala), [35, 36, 37, 38, 39, 40]);
    // The listeners of new rows work.
    let focused = |index| Event::Focus {
        node: NodeId(field(index)),
    };
    assert_eq!(scala.events(), (1..=40).map(focused).collect::<Vec<_>>());
    // A row that had the focus is a used one.
    assert!(rows.held().starts_with(&[0, 1, 2]));
    app.end();
}

#[test]
fn a_shorter_list_shows_its_last_rows() {
    let (scala, mut app, rows) = list_app();
    scroll_rows(&mut app, 5_000.0);
    // The app removed all rows after the row 9, and none of the rows that the tree has is left.
    let old = std::mem::take(&mut *rows.held.borrow_mut());
    let mut commands: Vec<Command> = (old.iter())
        .flat_map(|index| {
            let id = NodeId(row(*index));
            let parent = LIST;
            [
                Command::RemoveChild { parent, child: id },
                Command::RemoveNode { id },
            ]
        })
        .collect();
    commands.push(set_rows(10, 20.0, &BTreeSet::new()));
    scala.requests.borrow_mut().clear();
    send(&scala, &app, &commands);
    let first = scala.requests.borrow().first().cloned();
    assert_eq!(
        first,
        Some(Event::RowsNeeded {
            node: LIST,
            first: RowIndex::new(0).expect("valid"),
            count: RowCount::new(10).expect("valid"),
            keep: Vec::new(),
        })
    );
    app.end();
}

#[test]
fn a_list_with_no_answer_stays_empty_and_asks_again_in_the_next_frame() {
    let mut config = vec![create(1, NodeKind::VirtualList)];
    config.push(style(1, vec![StyleProperty::Height(length(100.0))]));
    config.push(Command::SetRows {
        id: NodeId(1),
        count: RowCount::new(3).expect("valid"),
        // It counts as 1 pixel.
        height: AbsoluteLength::InPixels(Pixels::ZERO),
        indexes: Vec::new(),
    });
    config.push(open(1, 1));
    let scala = Scala::new(&config, no_reaction);
    let app = TestApp::launch(&scala.shim);
    assert!(scala.shim.drawn_texts().is_empty());
    let before = scala.requests.borrow().len();
    app.update(|cx| cx.refresh_windows());
    assert_eq!(scala.requests.borrow().len(), before + 1);
    app.end();
}

#[test]
fn a_press_in_the_list_selects_text_in_the_right_row() {
    let (scala, mut app, _rows) = list_app();
    scroll_rows(&mut app, 100.0);
    let (x, y, width, height) = app.bounds(NodeId(field(103))).expect("the field shows");
    app.button_down(x + width / 2.0, y + height / 2.0, MouseButton::Left);
    app.button_up(x + width / 2.0, y + height / 2.0, MouseButton::Left);
    assert_eq!(scala.shim.drawn_focus(), Some(NodeId(field(103))));
    app.end();
}
