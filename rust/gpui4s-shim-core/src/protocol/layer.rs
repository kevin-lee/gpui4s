use super::error::{CodeKind, ProtocolError};
use super::event::Position;
use super::number::Pixels;
use super::reader::{Read, Reader, Result};
use super::style::coded_enum;
#[cfg(any(test, feature = "test-support"))]
use super::writer::{Write, Writer};

coded_enum! {
    /// The side of an element where its popup shows.
    Side (Side) {
        Below = 0,
        Above = 1,
        Right = 2,
        Left = 3,
    }
}

coded_enum! {
    /// Which edges of a popup and its element are in one line. For a popup below its element, `Start` is
    /// the left edge.
    Alignment (Alignment) {
        Start = 0,
        Center = 1,
        End = 2,
    }
}

/// Where a popup shows. The shim moves it when it does not fit into the window.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Placement {
    /// Next to the parent of the popup.
    Beside {
        side: Side,
        alignment: Alignment,
        /// The space between the parent and the popup.
        gap: Pixels,
    },
    /// With its top left corner at a place in the window.
    At { position: Position },
}

/// How a node shows: in the layout of its parent, or over all other elements.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub enum Layer {
    #[default]
    InLayout,
    Popup {
        placement: Placement,
    },
    /// A popup that takes the focus, and whose keys the shim handles.
    Menu {
        placement: Placement,
    },
    /// It shows at the mouse, a short time after the mouse stopped over the parent.
    Tooltip,
}

impl Layer {
    /// The place of a popup or a menu.
    pub fn placement(self) -> Option<Placement> {
        match self {
            Layer::Popup { placement } | Layer::Menu { placement } => Some(placement),
            Layer::InLayout | Layer::Tooltip => None,
        }
    }
}

/// The first byte of a [`Placement`].
mod placement {
    pub const BESIDE: u8 = 0;
    pub const AT: u8 = 1;
}

/// The first byte of a [`Layer`].
mod layer_code {
    pub const IN_LAYOUT: u8 = 0;
    pub const POPUP: u8 = 1;
    pub const MENU: u8 = 2;
    pub const TOOLTIP: u8 = 3;
}

impl Read for Placement {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let at = reader.position();
        match reader.u8()? {
            placement::BESIDE => Ok(Placement::Beside {
                side: Side::read(reader)?,
                alignment: Alignment::read(reader)?,
                gap: Pixels::read(reader)?,
            }),
            placement::AT => Ok(Placement::At {
                position: Position::read(reader)?,
            }),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::Placement,
                code: u32::from(code),
                position: at,
            }),
        }
    }
}

impl Read for Layer {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let at = reader.position();
        match reader.u8()? {
            layer_code::IN_LAYOUT => Ok(Layer::InLayout),
            layer_code::POPUP => Ok(Layer::Popup {
                placement: Placement::read(reader)?,
            }),
            layer_code::MENU => Ok(Layer::Menu {
                placement: Placement::read(reader)?,
            }),
            layer_code::TOOLTIP => Ok(Layer::Tooltip),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::Layer,
                code: u32::from(code),
                position: at,
            }),
        }
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for Placement {
    fn write(&self, writer: &mut Writer) {
        match self {
            Placement::Beside {
                side,
                alignment,
                gap,
            } => {
                writer.u8(placement::BESIDE);
                side.write(writer);
                alignment.write(writer);
                gap.write(writer);
            }
            Placement::At { position } => {
                writer.u8(placement::AT);
                position.write(writer);
            }
        }
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for Layer {
    fn write(&self, writer: &mut Writer) {
        match self {
            Layer::InLayout => writer.u8(layer_code::IN_LAYOUT),
            Layer::Popup { placement } => {
                writer.u8(layer_code::POPUP);
                placement.write(writer);
            }
            Layer::Menu { placement } => {
                writer.u8(layer_code::MENU);
                placement.write(writer);
            }
            Layer::Tooltip => writer.u8(layer_code::TOOLTIP),
        }
    }
}
