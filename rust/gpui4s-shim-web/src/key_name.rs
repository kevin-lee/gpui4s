//! Which keys the page holds while the Input Method Editor (IME) has text that is not finished, and their
//! names. See `js/held-keys.js`.

/// What a browser tells about a key that went down.
#[derive(Debug, Clone, Copy, Default)]
pub struct Press<'a> {
    /// The name, for example `s`. Some browsers give only `Process` while the IME has text.
    pub key: &'a str,
    /// The place on the keyboard, for example `KeyS`. It does not depend on the layout.
    pub code: &'a str,
    pub meta: bool,
    pub control: bool,
    pub alt: bool,
    pub shift: bool,
}

/// The name of a key that can be a shortcut. `None` means that the IME keeps the key.
pub fn shortcut_name(press: Press) -> Option<String> {
    let Press {
        key,
        code,
        meta,
        control,
        alt,
        shift,
    } = press;
    // Control and Alt together type a character on some keyboards.
    let is_command = meta || (control && !alt);
    if !is_command || is_modifier(key) {
        None
    } else if key.is_ascii() && !matches!(key, "" | "Process" | "Unidentified" | "Dead") {
        Some(key.to_owned())
    } else {
        name_of_place(code, shift)
    }
}

fn is_modifier(key: &str) -> bool {
    matches!(
        key,
        "Meta" | "Control" | "Alt" | "AltGraph" | "Shift" | "CapsLock" | "Fn"
    )
}

/// The name on a keyboard with the layout of the United States, which the Korean input source of macOS has too.
/// A browser that gives no name does not tell the layout.
fn name_of_place(code: &str, shift: bool) -> Option<String> {
    let character =
        |plain: char, shifted: char| Some(if shift { shifted } else { plain }.to_string());
    let last = code.chars().last()?;
    match code {
        "Enter" | "Escape" | "Backspace" | "Delete" | "Tab" | "ArrowLeft" | "ArrowRight"
        | "ArrowUp" | "ArrowDown" | "Home" | "End" | "PageUp" | "PageDown" | "Insert" => {
            Some(code.to_owned())
        }
        "NumpadEnter" => Some("Enter".to_owned()),
        "Space" => character(' ', ' '),
        "Minus" => character('-', '_'),
        "Equal" => character('=', '+'),
        "BracketLeft" => character('[', '{'),
        "BracketRight" => character(']', '}'),
        "Backslash" => character('\\', '|'),
        "Semicolon" => character(';', ':'),
        "Quote" => character('\'', '"'),
        "Backquote" => character('`', '~'),
        "Comma" => character(',', '<'),
        "Period" => character('.', '>'),
        "Slash" => character('/', '?'),
        _ => {
            if let Some(number) = code.strip_prefix('F') {
                number.parse::<u8>().ok().map(|_| code.to_owned())
            } else if code.starts_with("Key") && code.len() == 4 {
                character(last.to_ascii_lowercase(), last)
            } else if code.starts_with("Digit") {
                let shifted = ")!@#$%^&*(".chars().nth(last.to_digit(10)? as usize)?;
                character(last, shifted)
            } else if code.starts_with("Numpad") {
                last.is_ascii_digit().then(|| last.to_string())
            } else {
                None
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn command<'a>(key: &'a str, code: &'a str) -> Press<'a> {
        Press {
            key,
            code,
            meta: true,
            ..Press::default()
        }
    }

    fn name(press: Press) -> Option<String> {
        shortcut_name(press)
    }

    #[test]
    fn a_name_of_the_browser_stays_as_it_is() {
        // On a Dvorak keyboard, the key `s` has the place of `;`.
        for (key, code) in [
            ("s", "KeyS"),
            ("s", "Semicolon"),
            ("Enter", "Enter"),
            ("?", ""),
        ] {
            assert_eq!(name(command(key, code)).as_deref(), Some(key));
        }
    }

    #[test]
    fn a_key_with_no_useful_name_gets_the_one_of_its_place() {
        for (code, expected) in [
            ("KeyS", "s"),
            ("Digit1", "1"),
            ("Numpad7", "7"),
            ("Enter", "Enter"),
            ("NumpadEnter", "Enter"),
            ("ArrowLeft", "ArrowLeft"),
            ("Backspace", "Backspace"),
            ("Space", " "),
            ("Comma", ","),
            ("Slash", "/"),
            ("F5", "F5"),
        ] {
            for key in ["Process", "Unidentified", "ㄴ"] {
                assert_eq!(
                    name(command(key, code)).as_deref(),
                    Some(expected),
                    "{key} {code}"
                );
            }
        }
    }

    #[test]
    fn shift_changes_the_name_as_in_a_browser() {
        for (code, expected) in [
            ("KeyS", "S"),
            ("Digit1", "!"),
            ("Slash", "?"),
            ("Enter", "Enter"),
        ] {
            let press = Press {
                shift: true,
                ..command("Process", code)
            };
            assert_eq!(name(press).as_deref(), Some(expected), "{code}");
        }
    }

    #[test]
    fn a_key_that_types_and_an_unknown_place_belong_to_the_ime() {
        let typed = |key, code| Press {
            meta: false,
            ..command(key, code)
        };
        for press in [
            typed("Enter", "Enter"),
            typed("Escape", "Escape"),
            typed("Backspace", "Backspace"),
            typed("Process", "KeyS"),
            // Control and Alt together type a character on some keyboards.
            Press {
                control: true,
                alt: true,
                ..typed("Process", "KeyQ")
            },
            command("Meta", "MetaLeft"),
            command("Process", "MetaLeft"),
            command("Shift", "ShiftLeft"),
            command("Process", ""),
            command("Process", "KeyboardLayoutSelect"),
        ] {
            assert_eq!(name(press), None, "{press:?}");
        }
    }

    #[test]
    fn control_is_the_command_key_of_the_other_systems() {
        let press = Press {
            meta: false,
            control: true,
            ..command("Process", "KeyS")
        };
        assert_eq!(name(press).as_deref(), Some("s"));
    }
}
