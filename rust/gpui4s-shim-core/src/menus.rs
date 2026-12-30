//! The menus in the menu bar of the platform.
//!
//! An item calls an action by its name, as a key binding does ([`crate::actions`]), or a command that the shim
//! knows. The shim draws no menu, so it gives a description to GPUI, which makes the menus of macOS.
//!
//! GPUI shows the keys of an item only when its keymap has them. But GPUI also calls the actions of its keymap,
//! before a text field gets a key. So each key binding here needs a context that no window has. GPUI then finds
//! it for the menus and never for a key.
//!
//! macOS gives a key with Command first to the window, and then to the menus when the window did not use it.
//! Therefore:
//!
//! - A key that types text does not show in a menu, because macOS would take it away from a text field.
//! - The shim remembers that a text field or the Input Method Editor (IME) keeps a key ([`Shim::refuse_key`]).
//!   The menu item with this key then does nothing.
//!
//! GPUI asks only for the type of an action if an item is gray. So a gray item has a different type, with no
//! listener, and the shim makes the menus again when an item becomes gray.

use std::collections::BTreeSet;
use std::rc::Rc;

use gpui::{Action, App, KeyBindingContextPredicate, OsAction, SharedString, Window};

use crate::app::Shim;
use crate::protocol::{
    KeyBinding, Menu, MenuCommand, MenuItem, MenuMark, Modifiers, NodeId, Shortcut,
};
use crate::text_field::FieldCommand;
use crate::tree::{Node, RetainedTree};

/// The context of the keys. No element has it.
const NO_WINDOW: &str = "gpui4s_menu_bar";

/// An item that calls an action of the app.
#[derive(Debug, Clone, PartialEq, Action)]
#[action(namespace = gpui4s, no_json, no_register)]
pub(crate) struct CallAction {
    pub action: SharedString,
}

/// The same item while no element handles the action. It has no listener, so it is gray.
#[derive(Debug, Clone, PartialEq, Action)]
#[action(namespace = gpui4s, no_json, no_register)]
pub(crate) struct GrayAction {
    pub action: SharedString,
}

/// An item that does something with no message to Scala.
#[derive(Debug, Clone, PartialEq, Action)]
#[action(namespace = gpui4s, no_json, no_register)]
pub(crate) struct RunCommand {
    pub command: MenuCommand,
}

/// Listens to the items. Call it one time.
pub(crate) fn listen(shim: &Rc<Shim>, cx: &mut App) {
    let of_action = shim.clone();
    cx.on_action(move |item: &CallAction, cx| {
        if !of_action.refuses_key() {
            let (shim, action) = (of_action.clone(), item.action.clone());
            // GPUI has the window now, and gives it back before a deferred function runs.
            cx.defer(move |cx| shim.call_from_menu(&action, cx));
        }
    });
    let of_command = shim.clone();
    cx.on_action(move |item: &RunCommand, cx| {
        let command = item.command;
        if field_command(command).is_none() || !of_command.refuses_key() {
            let shim = of_command.clone();
            cx.defer(move |cx| shim.run_menu_command(command, cx));
        }
    });
}

/// The names of the actions that the items call.
pub(crate) fn called_actions(menus: &[Menu]) -> BTreeSet<String> {
    let mut actions = BTreeSet::new();
    let mut waiting: Vec<&Menu> = menus.iter().collect();
    while let Some(menu) = waiting.pop() {
        for item in &menu.items {
            match item {
                MenuItem::Call { action, .. } => {
                    actions.insert(action.clone());
                }
                MenuItem::Submenu { menu } => waiting.push(menu),
                MenuItem::Separator | MenuItem::Standard { .. } => {}
            }
        }
    }
    actions
}

/// The first node from `start` up to the root that handles the action.
pub(crate) fn handler_of(tree: &RetainedTree, start: NodeId, action: &str) -> Option<NodeId> {
    std::iter::once(start)
        .chain(tree.ancestors(start))
        .find(|&id| {
            (tree.node(id).and_then(Node::frame))
                .is_some_and(|frame| frame.actions.iter().any(|handled| handled == action))
        })
}

/// Gives the menus to the platform. `available` has the actions that an element handles now.
pub(crate) fn show(tree: &RetainedTree, available: &BTreeSet<String>, cx: &mut App) {
    let context = KeyBindingContextPredicate::parse(NO_WINDOW)
        .ok()
        .map(Rc::new);
    let is_mac = cx.platform_info().is_mac();
    let os = cx.platform_info().os;
    let bind = |keys: String, action: Box<dyn Action>, cx: &App| {
        // The name of a key can be wrong, and then the item shows no key.
        gpui::KeyBinding::load(&keys, action, context.clone(), false, None, cx).ok()
    };
    let standard = STANDARD_KEYS
        .iter()
        .filter_map(|&(command, keys)| bind(keys.to_owned(), Box::new(RunCommand { command }), cx));
    let of_app = (tree.key_bindings().iter())
        .filter(|binding| shows_in_a_menu(&binding.shortcut))
        // GPUI would read it as several keys.
        .filter(|binding| !binding.shortcut.key.contains(char::is_whitespace))
        .filter_map(|KeyBinding { shortcut, action }| {
            let keys = shortcut_keystroke(shortcut, is_mac).unparse(os);
            bind(keys, item_action(action, available), cx)
        });
    let bindings: Vec<gpui::KeyBinding> = of_app.chain(standard).collect();
    // No other code of the shim or of an app has key bindings in GPUI.
    cx.clear_key_bindings();
    cx.bind_keys(bindings);
    cx.set_menus(tree.menus().iter().map(|menu| menu_of(menu, available)));
}

const STANDARD_KEYS: &[(MenuCommand, &str)] = &[
    (MenuCommand::Hide, "cmd-h"),
    (MenuCommand::HideOthers, "alt-cmd-h"),
    (MenuCommand::Quit, "cmd-q"),
    (MenuCommand::Undo, "cmd-z"),
    (MenuCommand::Redo, "shift-cmd-z"),
    (MenuCommand::Cut, "cmd-x"),
    (MenuCommand::Copy, "cmd-c"),
    (MenuCommand::Paste, "cmd-v"),
    (MenuCommand::SelectAll, "cmd-a"),
    (MenuCommand::Minimize, "cmd-m"),
    (MenuCommand::CloseWindow, "cmd-w"),
];

/// Only a key with Command or Control, or a function key, types no text on each keyboard.
fn shows_in_a_menu(shortcut: &Shortcut) -> bool {
    let Modifiers {
        control, platform, ..
    } = shortcut.modifiers;
    let is_function_key = (shortcut.key.strip_prefix('f'))
        .is_some_and(|number| number.parse::<u8>().is_ok_and(|number| number > 0));
    control || platform || shortcut.secondary || is_function_key
}

/// The key as a person presses it on this platform.
pub(crate) fn shortcut_keystroke(shortcut: &Shortcut, is_mac: bool) -> gpui::Keystroke {
    let Shortcut {
        key,
        modifiers,
        secondary,
    } = shortcut;
    gpui::Keystroke {
        modifiers: gpui::Modifiers {
            control: modifiers.control || (*secondary && !is_mac),
            alt: modifiers.alt,
            shift: modifiers.shift,
            platform: modifiers.platform || (*secondary && is_mac),
            function: modifiers.function,
        },
        key: key.clone(),
        key_char: None,
    }
}

fn item_action(action: &str, available: &BTreeSet<String>) -> Box<dyn Action> {
    let name = SharedString::from(action.to_owned());
    if available.contains(action) {
        Box::new(CallAction { action: name })
    } else {
        Box::new(GrayAction { action: name })
    }
}

/// The decoder limits the number of menus inside each other.
fn menu_of(menu: &Menu, available: &BTreeSet<String>) -> gpui::Menu {
    let items = menu.items.iter().map(|item| match item {
        MenuItem::Separator => gpui::MenuItem::separator(),
        MenuItem::Call {
            label,
            action,
            mark,
        } => gpui::MenuItem::Action {
            name: label.clone().into(),
            action: item_action(action, available),
            os_action: None,
            checked: *mark == MenuMark::Checked,
            disabled: !available.contains(action),
        },
        MenuItem::Standard { label, command } => gpui::MenuItem::Action {
            name: label.clone().into(),
            action: Box::new(RunCommand { command: *command }),
            os_action: os_action(*command),
            checked: false,
            disabled: false,
        },
        MenuItem::Submenu { menu } => gpui::MenuItem::submenu(menu_of(menu, available)),
    });
    gpui::Menu::new(menu.title.clone()).items(items)
}

/// With it, the item also works in a text field of macOS, for example in the save dialog.
fn os_action(command: MenuCommand) -> Option<OsAction> {
    match command {
        MenuCommand::Undo => Some(OsAction::Undo),
        MenuCommand::Redo => Some(OsAction::Redo),
        MenuCommand::Cut => Some(OsAction::Cut),
        MenuCommand::Copy => Some(OsAction::Copy),
        MenuCommand::Paste => Some(OsAction::Paste),
        MenuCommand::SelectAll => Some(OsAction::SelectAll),
        MenuCommand::Hide
        | MenuCommand::HideOthers
        | MenuCommand::ShowAll
        | MenuCommand::Quit
        | MenuCommand::Minimize
        | MenuCommand::Zoom
        | MenuCommand::CloseWindow => None,
    }
}

/// What the command does in a text field.
pub(crate) fn field_command(command: MenuCommand) -> Option<FieldCommand> {
    os_action(command).map(|action| match action {
        OsAction::Undo => FieldCommand::Undo,
        OsAction::Redo => FieldCommand::Redo,
        OsAction::Cut => FieldCommand::Cut,
        OsAction::Copy => FieldCommand::Copy,
        OsAction::Paste => FieldCommand::Paste,
        OsAction::SelectAll => FieldCommand::SelectAll,
    })
}

/// Does what a command does with a window.
pub(crate) fn run_in_window(
    shim: &Rc<Shim>,
    command: MenuCommand,
    window: &mut Window,
    cx: &mut App,
) {
    match command {
        MenuCommand::Minimize => window.minimize_window(),
        MenuCommand::Zoom => window.zoom_window(),
        MenuCommand::CloseWindow => {
            if shim.should_close(window, cx) {
                window.remove_window();
            }
        }
        MenuCommand::Hide
        | MenuCommand::HideOthers
        | MenuCommand::ShowAll
        | MenuCommand::Quit
        | MenuCommand::Undo
        | MenuCommand::Redo
        | MenuCommand::Cut
        | MenuCommand::Copy
        | MenuCommand::Paste
        | MenuCommand::SelectAll => {}
    }
}
