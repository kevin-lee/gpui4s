//! Popups, menus and tooltips in a test window: their place, the mouse, the keys and the focus.

use super::*;
use crate::protocol::{Alignment, Focusability, Overflow, RowCount, RowIndex, Side};

const BUTTON: u64 = 2;
const POPUP: u64 = 3;
const FIELD: u64 = 4;
const OTHER: u64 = 5;
const FIRST: u64 = 10;
const SECOND: u64 = 11;
const THIRD: u64 = 12;

fn beside(side: Side, alignment: Alignment) -> Placement {
    Placement::Beside {
        side,
        alignment,
        gap: pixels(4.0),
    }
}

fn below() -> Placement {
    beside(Side::Below, Alignment::Start)
}

fn at(x: f32, y: f32) -> Placement {
    Placement::At {
        position: Position {
            x: pixels(x),
            y: pixels(y),
        },
    }
}

fn layer(id: u64, layer: Layer) -> Command {
    Command::SetLayer {
        id: NodeId(id),
        layer,
    }
}

fn popup(id: u64, placement: Placement) -> Command {
    layer(id, Layer::Popup { placement })
}

fn menu(id: u64) -> Command {
    layer(id, Layer::Menu { placement: below() })
}

fn sized(id: u64, width: f32, height: f32) -> Command {
    style(
        id,
        vec![
            StyleProperty::Width(length(width)),
            StyleProperty::Height(length(height)),
        ],
    )
}

fn tab_stop(id: u64) -> Command {
    Command::SetFocusability {
        id: NodeId(id),
        focusability: Focusability::TabStop { index: 0 },
    }
}

fn focus(id: u64) -> Command {
    Command::FocusNode { id: NodeId(id) }
}

fn take_out(parent: u64, child: u64) -> Vec<Command> {
    vec![
        Command::RemoveChild {
            parent: NodeId(parent),
            child: NodeId(child),
        },
        Command::RemoveNode { id: NodeId(child) },
    ]
}

fn dismissed(id: u64) -> Event {
    Event::Dismissed { node: NodeId(id) }
}

/// The window of 300 x 200 has a column: the button 2 of 100 x 20, the field 4 of 100 x 20 and the button 5
/// of 100 x 20. All of them can have the focus, and the 2 buttons can be clicked.
fn base() -> Vec<Command> {
    vec![
        create(1, NodeKind::Div),
        style(
            1,
            vec![
                StyleProperty::Display(Display::Flex),
                StyleProperty::FlexDirection(FlexDirection::Column),
            ],
        ),
        create(BUTTON, NodeKind::Div),
        create(FIELD, NodeKind::TextField),
        create(OTHER, NodeKind::Div),
        sized(BUTTON, 100.0, 20.0),
        sized(FIELD, 100.0, 20.0),
        sized(OTHER, 100.0, 20.0),
        listen(BUTTON),
        listen(OTHER),
        tab_stop(BUTTON),
        tab_stop(FIELD),
        tab_stop(OTHER),
        insert(1, 0, BUTTON),
        insert(1, 1, FIELD),
        insert(1, 2, OTHER),
    ]
}

/// The popup 3 of 60 x 40 in the button 2, with the text "popup" of the node 6.
fn popup_of_button(placement: Placement) -> Vec<Command> {
    vec![
        create(POPUP, NodeKind::Div),
        popup(POPUP, placement),
        sized(POPUP, 60.0, 40.0),
        listen_to(POPUP, &[EventKind::Dismiss]),
        create(6, NodeKind::Text),
        text(6, "popup"),
        insert(POPUP, 0, 6),
        insert(BUTTON, 0, POPUP),
    ]
}

/// The menu 3 in the button 2 with 3 items of 60 x 10. Each one can be clicked.
fn menu_of_button() -> Vec<Command> {
    let mut commands = vec![
        create(POPUP, NodeKind::Div),
        menu(POPUP),
        listen_to(POPUP, &[EventKind::Dismiss]),
    ];
    for (index, item) in (0..).zip([FIRST, SECOND, THIRD]) {
        commands.extend([
            create(item, NodeKind::Div),
            sized(item, 60.0, 10.0),
            listen(item),
            Command::SetFocusability {
                id: NodeId(item),
                focusability: Focusability::Focusable,
            },
            insert(POPUP, index, item),
        ]);
    }
    commands.push(insert(BUTTON, 0, POPUP));
    commands
}

fn launch(more: Vec<Command>) -> (Scala, TestApp) {
    let mut config = base();
    config.extend(more);
    config.push(open(1, 1));
    let scala = Scala::new(&config, no_reaction);
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    (scala, app)
}

fn place(app: &TestApp, id: u64) -> (f32, f32, f32, f32) {
    app.bounds(NodeId(id)).expect("the node shows")
}

fn focused(scala: &Scala, app: &TestApp) -> Option<u64> {
    // The shim records the focus when it draws.
    app.update(|cx| cx.refresh_windows());
    scala.shim.drawn_focus().map(|node| node.0)
}

#[test]
fn a_popup_shows_next_to_its_parent_and_takes_no_space() {
    let cases = [
        (Side::Below, Alignment::Start, 0.0, 24.0),
        (Side::Below, Alignment::Center, 20.0, 24.0),
        (Side::Below, Alignment::End, 40.0, 24.0),
        (Side::Right, Alignment::Start, 104.0, 0.0),
    ];
    for (side, alignment, x, y) in cases {
        let (scala, app) = launch(popup_of_button(beside(side, alignment)));
        let found = place(&app, POPUP);
        // The shim keeps 4 pixels free at the edge of the window only for a popup that does not fit.
        assert_eq!(found, (x, y, 60.0, 40.0), "{side:?} {alignment:?}");
        assert_eq!(place(&app, BUTTON), (0.0, 0.0, 100.0, 20.0));
        assert_eq!(place(&app, FIELD), (0.0, 20.0, 100.0, 20.0));
        assert!(scala.shim.drawn_texts().contains(&"popup".to_owned()));
        app.end();
    }
}

/// The button is in the middle of the window, so the popup fits on each side.
#[test]
fn a_popup_shows_on_each_side_of_its_parent() {
    let margin = StyleProperty::MarginTop(length(100.0));
    let left = StyleProperty::MarginLeft(length(100.0));
    let cases = [
        (Side::Above, Alignment::Start, 100.0, 56.0),
        (Side::Above, Alignment::Center, 120.0, 56.0),
        (Side::Above, Alignment::End, 140.0, 56.0),
        (Side::Right, Alignment::Start, 204.0, 100.0),
        (Side::Right, Alignment::Center, 204.0, 90.0),
        (Side::Right, Alignment::End, 204.0, 80.0),
        (Side::Left, Alignment::Start, 36.0, 100.0),
        (Side::Left, Alignment::Center, 36.0, 90.0),
        (Side::Left, Alignment::End, 36.0, 80.0),
    ];
    for (side, alignment, x, y) in cases {
        let mut commands = popup_of_button(beside(side, alignment));
        commands.push(style(BUTTON, vec![margin, left]));
        let (_scala, app) = launch(commands);
        assert_eq!(
            place(&app, POPUP),
            (x, y, 60.0, 40.0),
            "{side:?} {alignment:?}"
        );
        app.end();
    }
}

#[test]
fn a_popup_that_does_not_fit_goes_to_the_other_side_or_stays_in_the_window() {
    // No space above the button.
    let (_scala, app) = launch(popup_of_button(beside(Side::Above, Alignment::Start)));
    assert_eq!(place(&app, POPUP), (0.0, 24.0, 60.0, 40.0));
    app.end();

    let (_scala, app) = launch(popup_of_button(at(290.0, 190.0)));
    assert_eq!(place(&app, POPUP), (236.0, 156.0, 60.0, 40.0));
    app.end();

    let (_scala, app) = launch(popup_of_button(at(150.0, 50.0)));
    assert_eq!(place(&app, POPUP), (150.0, 50.0, 60.0, 40.0));
    app.end();
}

/// The popup has no size, so it is as large as its text. Its text has the size of the text of its parent.
#[test]
fn a_popup_is_as_large_as_its_content_and_has_the_text_style_of_its_parent() {
    let (_scala, app) = launch(vec![
        style(
            BUTTON,
            vec![StyleProperty::TextSize(AbsoluteLength::InPixels(pixels(
                20.0,
            )))],
        ),
        create(POPUP, NodeKind::Div),
        popup(POPUP, below()),
        create(6, NodeKind::Div),
        style(
            6,
            vec![
                StyleProperty::Width(Length::Definite(DefiniteLength::Absolute(
                    AbsoluteLength::InPixels(pixels(30.0)),
                ))),
                StyleProperty::Height(length(10.0)),
            ],
        ),
        create(7, NodeKind::Div),
        create(8, NodeKind::Text),
        text(8, "a"),
        insert(7, 0, 8),
        insert(POPUP, 0, 6),
        insert(POPUP, 1, 7),
        insert(BUTTON, 0, POPUP),
    ]);
    let (_, _, width, height) = place(&app, POPUP);
    let (_, _, _, line) = place(&app, 7);
    assert_eq!(width, 30.0);
    assert_eq!(height, 10.0 + line);
    // The line height of GPUI is larger than the text.
    assert!(line > 20.0, "{line}");
    app.end();
}

#[test]
fn a_container_around_the_parent_does_not_cut_a_popup_off() {
    let mut commands = popup_of_button(below());
    commands.push(style(
        BUTTON,
        vec![
            StyleProperty::OverflowX(Overflow::Hidden),
            StyleProperty::OverflowY(Overflow::Hidden),
        ],
    ));
    commands.push(listen_to(POPUP, &[EventKind::Click]));
    let (scala, mut app) = launch(commands);
    // The center is outside the button, and the click reaches the popup.
    assert!(app.click(NodeId(POPUP), Modifiers::none()));
    assert_eq!(scala.clicks()[0], NodeId(POPUP));
    app.end();
}

#[test]
fn the_mouse_does_not_reach_what_is_below_a_popup() {
    let (scala, app) = launch(popup_of_button(below()));
    // The popup covers the button 5 there.
    app.click_at(30.0, 50.0);
    assert!(
        !scala.clicks().contains(&NodeId(OTHER)),
        "{:?}",
        scala.events()
    );
    scala.forget();
    app.click_at(80.0, 50.0);
    assert_eq!(scala.clicks(), [NodeId(OTHER)]);
    app.end();
}

#[test]
fn a_press_outside_dismisses_and_a_press_on_the_popup_or_its_parent_does_not() {
    let (scala, app) = launch(popup_of_button(below()));
    app.button_down(30.0, 30.0, gpui::MouseButton::Left);
    app.button_up(30.0, 30.0, gpui::MouseButton::Left);
    app.click_at(80.0, 10.0);
    assert!(!scala.events().contains(&dismissed(POPUP)));
    // Each button of the mouse counts.
    for button in [gpui::MouseButton::Left, gpui::MouseButton::Right] {
        scala.forget();
        app.button_down(200.0, 150.0, button);
        assert_eq!(scala.events(), [dismissed(POPUP)]);
        app.button_up(200.0, 150.0, button);
    }
    app.end();
}

/// A popup at a place in the window, for example a context menu, often has a large parent.
#[test]
fn a_press_on_the_parent_dismisses_a_popup_at_a_place() {
    let (scala, app) = launch(popup_of_button(at(150.0, 50.0)));
    app.button_down(80.0, 10.0, gpui::MouseButton::Left);
    assert_eq!(scala.events()[0], dismissed(POPUP));
    app.end();
}

#[test]
fn a_popup_with_no_listener_gives_no_event() {
    let mut commands = popup_of_button(below());
    commands.push(stop_listening(POPUP));
    let (scala, app) = launch(commands);
    app.button_down(200.0, 150.0, gpui::MouseButton::Left);
    app.key("escape");
    assert_eq!(scala.events(), []);
    app.end();
}

/// The popup 20 is inside the popup 3.
fn nested() -> Vec<Command> {
    let mut commands = popup_of_button(below());
    commands.extend([
        create(20, NodeKind::Div),
        popup(20, beside(Side::Right, Alignment::Start)),
        sized(20, 60.0, 40.0),
        listen_to(20, &[EventKind::Dismiss]),
        insert(POPUP, 1, 20),
    ]);
    commands
}

#[test]
fn a_press_in_an_inner_popup_is_not_outside_the_outer_one() {
    let (scala, app) = launch(nested());
    assert_eq!(place(&app, 20), (64.0, 24.0, 60.0, 40.0));
    app.button_down(90.0, 40.0, gpui::MouseButton::Left);
    assert_eq!(scala.events(), []);
    app.button_up(90.0, 40.0, gpui::MouseButton::Left);
    // The inner popup belongs to the outer one, so a press there closes nothing.
    app.button_down(30.0, 30.0, gpui::MouseButton::Left);
    assert_eq!(scala.events(), []);
    app.button_up(30.0, 30.0, gpui::MouseButton::Left);
    app.button_down(200.0, 150.0, gpui::MouseButton::Left);
    let mut events = scala.events();
    events.sort_by_key(|event| format!("{event:?}"));
    assert_eq!(events, [dismissed(20), dismissed(POPUP)]);
    app.end();
}

/// Scala removes both popups for the first event, so the second one has no handler.
#[test]
fn a_popup_that_is_gone_gives_no_event() {
    let mut config = base();
    config.extend(nested());
    config.push(open(1, 1));
    let scala = Scala::new(&config, |event| match event {
        Event::Dismissed { .. } => take_out(BUTTON, POPUP),
        _ => vec![],
    });
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    app.button_down(200.0, 150.0, gpui::MouseButton::Left);
    assert_eq!(scala.events().len(), 1);
    app.end();
}

#[test]
fn escape_dismisses_the_popup_on_top_before_an_action_gets_the_key() {
    use crate::protocol::{KeyBinding, Shortcut};

    let mut commands = nested();
    commands.extend([
        Command::SetActions {
            id: NodeId(1),
            actions: vec!["cancel".to_owned()],
        },
        Command::SetKeyBindings {
            bindings: vec![KeyBinding {
                shortcut: Shortcut {
                    key: "escape".to_owned(),
                    modifiers: Default::default(),
                    secondary: false,
                },
                action: "cancel".to_owned(),
            }],
        },
    ]);
    let (scala, app) = launch(commands);
    app.key("escape");
    assert_eq!(scala.events(), [dismissed(20)]);
    send(&scala, &app, &take_out(POPUP, 20));
    scala.forget();
    app.key("escape");
    assert_eq!(scala.events(), [dismissed(POPUP)]);
    send(&scala, &app, &take_out(BUTTON, POPUP));
    scala.forget();
    app.key("escape");
    assert_eq!(
        scala.events(),
        [Event::ActionCalled {
            node: NodeId(1),
            action: "cancel".to_owned()
        }]
    );
    app.end();
}

#[test]
fn a_popup_leaves_the_focus_and_all_other_keys_in_a_text_field() {
    let (scala, app) = launch(vec![]);
    send(&scala, &app, &[focus(FIELD)]);
    app.type_text("a");
    send(&scala, &app, &popup_of_button(below()));
    assert_eq!(focused(&scala, &app), Some(FIELD));
    app.type_text("b");
    // These keys belong to a menu, and this is none.
    for key in ["home", "down", "up", "end", "left"] {
        app.key(key);
    }
    app.type_text("c");
    let state = scala.shim.field_state(NodeId(FIELD)).expect("the field");
    assert_eq!(state.text, "acb");
    assert!(!scala.events().contains(&dismissed(POPUP)));
    // The field does not use Escape.
    app.key("escape");
    assert!(scala.events().contains(&dismissed(POPUP)));
    app.end();
}

/// A browser, and macOS in some cases, marks the text that is not finished.
#[test]
fn escape_belongs_to_the_ime_while_it_has_marked_korean_text() {
    let (scala, app) = launch(popup_of_button(below()));
    send(&scala, &app, &[focus(FIELD)]);
    assert!(app.compose("하"));
    app.key("escape");
    assert!(!scala.events().contains(&dismissed(POPUP)));
    let state = scala.shim.field_state(NodeId(FIELD)).expect("the field");
    assert_eq!(state.marked, "하");
    assert!(app.commit("하"));
    app.key("escape");
    assert!(scala.events().contains(&dismissed(POPUP)));
    let state = scala.shim.field_state(NodeId(FIELD)).expect("the field");
    assert_eq!((state.text.as_str(), state.marked.as_str()), ("하", ""));
    app.end();
}

/// macOS types the syllable with no mark. The key finishes it, and the next letter starts a new one.
#[test]
fn escape_finishes_a_korean_syllable_with_no_mark_and_dismisses() {
    let (scala, app) = launch(popup_of_button(below()));
    send(&scala, &app, &[focus(FIELD)]);
    assert!(app.insert_text("ㅎ", None));
    assert!(app.insert_text("하", Some(0..1)));
    let state = scala.shim.field_state(NodeId(FIELD)).expect("the field");
    assert_eq!(state.marked, "하");
    app.key("escape");
    assert!(scala.events().contains(&dismissed(POPUP)));
    let state = scala.shim.field_state(NodeId(FIELD)).expect("the field");
    assert_eq!((state.text.as_str(), state.marked.as_str()), ("하", ""));
    app.end();
}

#[test]
fn a_field_keeps_its_text_its_cursor_and_the_ime_when_a_popup_comes_moves_and_goes() {
    let (scala, app) = launch(vec![]);
    send(&scala, &app, &[focus(FIELD)]);
    app.type_text("abc");
    app.key("left");
    assert!(app.compose("한"));
    let before = scala.shim.field_state(NodeId(FIELD));
    for commands in [
        popup_of_button(below()),
        vec![popup(POPUP, at(10.0, 100.0))],
        vec![menu(POPUP)],
        take_out(BUTTON, POPUP),
    ] {
        send(&scala, &app, &commands);
        assert_eq!(scala.shim.field_state(NodeId(FIELD)), before);
        assert_eq!(focused(&scala, &app), Some(FIELD));
    }
    app.end();
}

/// The popup is a sibling of the container that scrolls, and it is also inside it.
#[test]
fn a_scroll_offset_stays_when_a_popup_comes_and_goes() {
    let (scala, mut app) = launch(vec![
        create(30, NodeKind::Div),
        create(31, NodeKind::Div),
        style(
            30,
            vec![
                StyleProperty::Height(length(50.0)),
                StyleProperty::OverflowY(Overflow::Scroll),
            ],
        ),
        sized(31, 100.0, 500.0),
        insert(30, 0, 31),
        insert(1, 3, 30),
    ]);
    let delta = gpui::ScrollDelta::Pixels(gpui::point(px(0.0), px(-40.0)));
    assert!(app.scroll(NodeId(30), delta));
    let scrolled = place(&app, 31);
    assert_eq!(scrolled.1, 20.0);
    for parent in [BUTTON, 30, 31] {
        let mut commands = popup_of_button(below());
        commands.pop();
        commands.push(insert(parent, 0, POPUP));
        send(&scala, &app, &commands);
        assert_eq!(place(&app, 31), scrolled, "{parent}");
        send(&scala, &app, &take_out(parent, POPUP));
        assert_eq!(place(&app, 31), scrolled, "{parent}");
    }
    app.end();
}

#[test]
fn a_menu_takes_the_focus_and_gives_it_back() {
    let (scala, app) = launch(vec![]);
    for before in [FIELD, BUTTON] {
        send(&scala, &app, &[focus(before)]);
        send(&scala, &app, &menu_of_button());
        assert_eq!(focused(&scala, &app), Some(FIRST));
        send(&scala, &app, &take_out(BUTTON, POPUP));
        assert_eq!(focused(&scala, &app), Some(before));
    }
    app.end();
}

/// `Cmd.focus` and a click are newer than the focus before the menu.
#[test]
fn a_menu_does_not_take_the_focus_away_from_where_the_app_or_a_click_put_it() {
    let (scala, app) = launch(vec![]);
    send(&scala, &app, &[focus(BUTTON)]);
    send(&scala, &app, &menu_of_button());
    let mut commands = take_out(BUTTON, POPUP);
    commands.push(focus(OTHER));
    send(&scala, &app, &commands);
    assert_eq!(focused(&scala, &app), Some(OTHER));

    send(&scala, &app, &menu_of_button());
    app.button_down(80.0, 30.0, gpui::MouseButton::Left);
    app.button_up(80.0, 30.0, gpui::MouseButton::Left);
    send(&scala, &app, &take_out(BUTTON, POPUP));
    assert_eq!(focused(&scala, &app), Some(FIELD));
    app.end();
}

#[test]
fn the_keys_of_a_menu_go_from_item_to_item() {
    let (scala, app) = launch(menu_of_button());
    assert_eq!(focused(&scala, &app), Some(FIRST));
    for (key, expected) in [
        ("down", SECOND),
        ("down", THIRD),
        ("down", FIRST),
        ("up", THIRD),
        ("up", SECOND),
        ("home", FIRST),
        ("end", THIRD),
        ("tab", FIRST),
        ("shift-tab", THIRD),
        // It is no key of a menu.
        ("left", THIRD),
        ("cmd-up", THIRD),
    ] {
        app.key(key);
        assert_eq!(focused(&scala, &app), Some(expected), "{key}");
    }
    app.end();
}

#[test]
fn enter_clicks_the_item_also_when_the_app_has_an_action_for_the_key() {
    use crate::protocol::{KeyBinding, Shortcut};

    let bound = |key: &str| KeyBinding {
        shortcut: Shortcut {
            key: key.to_owned(),
            modifiers: Default::default(),
            secondary: false,
        },
        action: "any".to_owned(),
    };
    let mut commands = menu_of_button();
    commands.extend([
        Command::SetActions {
            id: NodeId(1),
            actions: vec!["any".to_owned()],
        },
        Command::SetKeyBindings {
            bindings: vec![bound("enter"), bound("space"), bound("down"), bound("x")],
        },
    ]);
    let (scala, app) = launch(commands);
    app.key("down");
    app.key("enter");
    assert_eq!(scala.clicks()[0], NodeId(SECOND));
    let is_action = |event: &Event| matches!(event, Event::ActionCalled { .. });
    assert!(!scala.events().iter().any(is_action));
    // A menu does not use the other keys.
    app.key("x");
    assert!(scala.events().iter().any(is_action));
    app.end();
}

/// A text field in a menu, for example for a search, keeps the keys that it uses.
#[test]
fn a_field_in_a_menu_keeps_its_keys() {
    let mut commands = menu_of_button();
    commands.extend([
        create(40, NodeKind::TextField),
        sized(40, 60.0, 20.0),
        tab_stop(40),
        insert(POPUP, 0, 40),
    ]);
    let (scala, app) = launch(commands);
    assert_eq!(focused(&scala, &app), Some(40));
    app.type_text("ab");
    app.key("home");
    app.type_text("c");
    let state = scala.shim.field_state(NodeId(40)).expect("the field");
    assert_eq!(state.text, "cab");
    assert!(app.compose("하"));
    app.key("tab");
    app.key("down");
    assert_eq!(focused(&scala, &app), Some(40));
    assert!(app.commit("하"));
    app.key("tab");
    assert_eq!(focused(&scala, &app), Some(FIRST));
    app.end();
}

#[test]
fn a_menu_with_no_item_leaves_the_focus() {
    let (scala, app) = launch(vec![]);
    send(&scala, &app, &[focus(OTHER)]);
    let mut commands = popup_of_button(below());
    commands.push(menu(POPUP));
    send(&scala, &app, &commands);
    assert_eq!(focused(&scala, &app), Some(OTHER));
    app.key("down");
    assert_eq!(focused(&scala, &app), Some(OTHER));
    app.key("escape");
    assert!(scala.events().contains(&dismissed(POPUP)));
    app.end();
}

/// The inner menu gives the focus back to its item in the outer one.
#[test]
fn a_menu_in_a_menu_gives_the_focus_back_to_the_outer_one() {
    let (scala, app) = launch(menu_of_button());
    app.key("down");
    send(
        &scala,
        &app,
        &[
            create(50, NodeKind::Div),
            menu(50),
            listen_to(50, &[EventKind::Dismiss]),
            create(51, NodeKind::Div),
            sized(51, 40.0, 10.0),
            tab_stop(51),
            insert(50, 0, 51),
            insert(SECOND, 0, 50),
        ],
    );
    assert_eq!(focused(&scala, &app), Some(51));
    // The keys belong to the menu on top.
    app.key("down");
    assert_eq!(focused(&scala, &app), Some(51));
    send(&scala, &app, &take_out(SECOND, 50));
    assert_eq!(focused(&scala, &app), Some(SECOND));
    app.end();
}

#[test]
fn more_than_8_popups_inside_each_other_do_not_end_the_process() {
    let mut commands = vec![];
    let mut parent = BUTTON;
    for id in 100..115 {
        commands.extend([
            create(id, NodeKind::Div),
            popup(id, below()),
            sized(id, 10.0, 5.0),
            insert(parent, 0, id),
        ]);
        parent = id;
    }
    let (_scala, app) = launch(commands);
    assert!(app.bounds(NodeId(107)).is_some());
    assert!(app.bounds(NodeId(108)).is_none());
    app.end();
}

/// GPUI draws the popups of one depth after the other, and says nothing about this order. The doc of `popup` in
/// Scala describes it.
#[test]
fn an_inner_popup_is_on_top_of_a_later_outer_one() {
    let mut commands = popup_of_button(at(0.0, 0.0));
    commands.extend([
        create(20, NodeKind::Div),
        popup(20, at(0.0, 0.0)),
        sized(20, 60.0, 40.0),
        listen(20),
        insert(POPUP, 1, 20),
        create(40, NodeKind::Div),
        popup(40, at(0.0, 0.0)),
        sized(40, 60.0, 40.0),
        listen(40),
        insert(OTHER, 0, 40),
    ]);
    let (scala, app) = launch(commands);
    app.click_at(30.0, 30.0);
    assert_eq!(scala.clicks(), [NodeId(20)]);
    // Without the inner one, the later one of the 2 outer popups is on top.
    send(&scala, &app, &take_out(POPUP, 20));
    scala.forget();
    app.click_at(30.0, 30.0);
    assert_eq!(scala.clicks(), [NodeId(40)]);
    app.end();
}

/// The docs of `popup` and `tooltip` in Scala say it.
#[test]
fn a_row_of_a_list_with_a_layer_is_a_normal_element() {
    let layers = [
        Layer::Tooltip,
        Layer::Popup { placement: below() },
        Layer::Menu { placement: below() },
    ];
    for row_layer in layers {
        let (scala, app) = launch(vec![
            create(70, NodeKind::VirtualList),
            sized(70, 100.0, 40.0),
            create(71, NodeKind::Div),
            layer(71, row_layer),
            sized(71, 50.0, 10.0),
            create(72, NodeKind::Text),
            text(72, "row"),
            insert(71, 0, 72),
            insert(70, 0, 71),
            Command::SetRows {
                id: NodeId(70),
                count: RowCount::new(1).expect("a valid count"),
                height: AbsoluteLength::InPixels(pixels(20.0)),
                indexes: vec![RowIndex::new(0).expect("a valid index")],
            },
            insert(1, 3, 70),
        ]);
        assert_eq!(place(&app, 71), (0.0, 60.0, 50.0, 10.0), "{row_layer:?}");
        assert!(scala.shim.drawn_texts().contains(&"row".to_owned()));
        app.end();
    }
}

const TOOLTIP: u64 = 60;

fn tooltip_of_button() -> Vec<Command> {
    vec![
        create(TOOLTIP, NodeKind::Div),
        layer(TOOLTIP, Layer::Tooltip),
        sized(TOOLTIP, 50.0, 10.0),
        create(61, NodeKind::Text),
        text(61, "tip"),
        insert(TOOLTIP, 0, 61),
        insert(BUTTON, 0, TOOLTIP),
    ]
}

fn shows_tooltip(scala: &Scala, app: &TestApp) -> bool {
    app.update(|cx| cx.refresh_windows());
    scala.shim.drawn_texts().contains(&"tip".to_owned())
}

#[test]
fn a_tooltip_shows_a_short_time_after_the_mouse_stopped_with_no_message() {
    let (scala, mut app) = launch(tooltip_of_button());
    assert!(!shows_tooltip(&scala, &app));
    assert!(app.move_over(NodeId(BUTTON)));
    app.advance(Duration::from_millis(400));
    assert!(!shows_tooltip(&scala, &app));
    app.advance(Duration::from_millis(200));
    assert!(shows_tooltip(&scala, &app));
    assert_eq!(place(&app, TOOLTIP), (51.0, 11.0, 50.0, 10.0));
    // The model can change the text while it shows.
    send(&scala, &app, &[text(61, "new")]);
    assert!(scala.shim.drawn_texts().contains(&"new".to_owned()));
    app.move_to(200.0, 150.0);
    app.update(|cx| cx.refresh_windows());
    assert!(!scala.shim.drawn_texts().contains(&"new".to_owned()));
    assert_eq!(scala.events(), []);
    app.end();
}

#[test]
fn a_tooltip_that_goes_away_while_it_shows_does_no_harm() {
    let (scala, mut app) = launch(tooltip_of_button());
    assert!(app.move_over(NodeId(BUTTON)));
    app.advance(Duration::from_millis(600));
    assert!(shows_tooltip(&scala, &app));
    send(&scala, &app, &take_out(BUTTON, TOOLTIP));
    assert!(!shows_tooltip(&scala, &app));
    app.end();
}

/// The parent of a tooltip needs an ID in GPUI. It must not change the IDs around a state.
#[test]
fn a_press_stays_when_a_tooltip_comes_and_goes() {
    let mut press_events = Vec::new();
    for commands in [tooltip_of_button(), popup_of_button(below())] {
        let (scala, mut app) = launch(vec![]);
        app.press(NodeId(BUTTON));
        send(&scala, &app, &commands);
        app.button_up(50.0, 10.0, gpui::MouseButton::Left);
        press_events.push(scala.clicks());
        app.end();
    }
    assert_eq!(press_events, [[NodeId(BUTTON)], [NodeId(BUTTON)]]);
}

/// While GPUI draws a question, neither a popup nor its keys work.
#[test]
fn a_question_covers_a_popup() {
    let mut commands = menu_of_button();
    commands.push(set_question());
    let (scala, app) = launch(commands);
    app.draw_questions_in_the_window();
    app.close_window();
    assert!(app.draws_a_question());
    app.click_at(30.0, 29.0);
    app.key("escape");
    app.key("down");
    assert_eq!(scala.clicks(), []);
    assert!(!scala.events().contains(&dismissed(POPUP)));
    app.end();
}
