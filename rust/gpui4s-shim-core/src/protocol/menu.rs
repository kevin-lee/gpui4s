use super::error::{CodeKind, ProtocolError};
use super::reader::{Read, Reader, Result};
use super::style::coded_enum;
#[cfg(any(test, feature = "test-support"))]
use super::writer::{Write, Writer};

coded_enum! {
    /// If a menu item has a check mark.
    MenuMark (MenuMark) {
        Unchecked = 0,
        Checked = 1,
    }
}

coded_enum! {
    /// Something that the shim does for a menu item, with no message to Scala.
    MenuCommand (MenuCommand) {
        Hide = 0,
        HideOthers = 1,
        ShowAll = 2,
        Quit = 3,
        Undo = 4,
        Redo = 5,
        Cut = 6,
        Copy = 7,
        Paste = 8,
        SelectAll = 9,
        Minimize = 10,
        Zoom = 11,
        CloseWindow = 12,
    }
}

/// A menu in the menu bar of the platform.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Menu {
    pub title: String,
    pub items: Vec<MenuItem>,
}

/// A line of a [`Menu`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MenuItem {
    Separator,
    /// Calls an action, as the keys of a key binding do.
    Call {
        label: String,
        action: String,
        mark: MenuMark,
    },
    Standard {
        label: String,
        command: MenuCommand,
    },
    Submenu {
        menu: Menu,
    },
}

impl Menu {
    /// A menu has at most this many levels of menus inside it. A menu at the last level knows no code for
    /// a submenu, so no batch can overflow the stack.
    pub const MAX_LEVELS: usize = 8;

    /// The empty title and the empty list of items.
    pub(super) const MIN_SIZE: usize = 8;

    fn read_at(level: usize, reader: &mut Reader<'_>) -> Result<Self> {
        let title = reader.string()?;
        let count = reader.length(1)?;
        let items = (0..count)
            .map(|_| MenuItem::read_at(level, reader))
            .collect::<Result<_>>()?;
        Ok(Menu { title, items })
    }
}

/// The first byte of a [`MenuItem`].
mod item_code {
    pub const SEPARATOR: u8 = 0;
    pub const CALL: u8 = 1;
    pub const STANDARD: u8 = 2;
    pub const SUBMENU: u8 = 3;
}

impl MenuItem {
    fn read_at(level: usize, reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        match reader.u8()? {
            item_code::SEPARATOR => Ok(MenuItem::Separator),
            item_code::CALL => Ok(MenuItem::Call {
                label: reader.string()?,
                action: reader.string()?,
                mark: MenuMark::read(reader)?,
            }),
            item_code::STANDARD => Ok(MenuItem::Standard {
                label: reader.string()?,
                command: MenuCommand::read(reader)?,
            }),
            item_code::SUBMENU if level < Menu::MAX_LEVELS => Ok(MenuItem::Submenu {
                menu: Menu::read_at(level + 1, reader)?,
            }),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::MenuItem,
                code: u32::from(code),
                position,
            }),
        }
    }
}

impl Read for Menu {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Menu::read_at(0, reader)
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for Menu {
    fn write(&self, writer: &mut Writer) {
        writer.string(&self.title);
        writer.list(&self.items);
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for MenuItem {
    fn write(&self, writer: &mut Writer) {
        match self {
            MenuItem::Separator => writer.u8(item_code::SEPARATOR),
            MenuItem::Call {
                label,
                action,
                mark,
            } => {
                writer.u8(item_code::CALL);
                writer.string(label);
                writer.string(action);
                mark.write(writer);
            }
            MenuItem::Standard { label, command } => {
                writer.u8(item_code::STANDARD);
                writer.string(label);
                command.write(writer);
            }
            MenuItem::Submenu { menu } => {
                writer.u8(item_code::SUBMENU);
                menu.write(writer);
            }
        }
    }
}
