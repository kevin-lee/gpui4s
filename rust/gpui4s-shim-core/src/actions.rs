//! The key bindings: which action a key calls, and which node handles it.

use gpui::{KeybindingKeystroke, Keystroke};

use crate::protocol::{NodeId, Shortcut};
use crate::tree::{Node, RetainedTree};

/// GPUI decides if the keys are the same. It knows, for example, that a person types `?` with Shift.
fn is_pressed(shortcut: &Shortcut, keystroke: &Keystroke, is_mac: bool) -> bool {
    let Shortcut {
        key,
        modifiers,
        secondary,
    } = shortcut;
    let expected = Keystroke {
        modifiers: gpui::Modifiers {
            control: modifiers.control || (*secondary && !is_mac),
            alt: modifiers.alt,
            shift: modifiers.shift,
            platform: modifiers.platform || (*secondary && is_mac),
            function: modifiers.function,
        },
        key: key.clone(),
        key_char: None,
    };
    keystroke.should_match(&KeybindingKeystroke::from_keystroke(expected))
}

/// The action that the key calls, with its node: the first one from `start` up to the root that handles
/// an action of this key. When a node handles more than one of them, the first binding decides.
pub(crate) fn called_action(
    tree: &RetainedTree,
    start: NodeId,
    keystroke: &Keystroke,
    is_mac: bool,
) -> Option<(NodeId, String)> {
    let called: Vec<&String> = (tree.key_bindings().iter())
        .filter(|binding| is_pressed(&binding.shortcut, keystroke, is_mac))
        .map(|binding| &binding.action)
        .collect();
    if called.is_empty() {
        return None;
    }
    std::iter::once(start)
        .chain(tree.ancestors(start))
        .find_map(|id| {
            let handled = &tree.node(id).and_then(Node::frame)?.actions;
            let action = called.iter().find(|action| handled.contains(action))?;
            Some((id, (*action).clone()))
        })
}
