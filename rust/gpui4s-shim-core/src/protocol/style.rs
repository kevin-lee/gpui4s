use super::error::{CodeKind, ProtocolError};
use super::number::{FlexFactor, Fraction, Opacity, Pixels, Rems};
use super::reader::{Read, Reader, Result};
#[cfg(any(test, feature = "test-support"))]
use super::writer::{Write, Writer};

/// Makes an enum whose cases have a code of 1 byte in the protocol.
macro_rules! coded_enum {
    ($(#[$doc:meta])* $name:ident ($kind:ident) { $($(#[$case_doc:meta])* $case:ident = $code:literal,)* }) => {
        $(#[$doc])*
        #[derive(Debug, Clone, Copy, PartialEq, Eq)]
        pub enum $name {
            $($(#[$case_doc])* $case,)*
        }

        impl $name {
            pub const ALL: &'static [$name] = &[$($name::$case,)*];

            /// The number of this case in the protocol.
            pub fn code(self) -> u8 {
                match self {
                    $($name::$case => $code,)*
                }
            }

            pub fn from_code(code: u8) -> Option<Self> {
                match code {
                    $($code => Some($name::$case),)*
                    _ => None,
                }
            }
        }

        impl $crate::protocol::reader::Read for $name {
            fn read(
                reader: &mut $crate::protocol::reader::Reader<'_>,
            ) -> $crate::protocol::reader::Result<Self> {
                reader.code($crate::protocol::error::CodeKind::$kind, $name::from_code)
            }
        }

        impl $crate::protocol::writer::Write for $name {
            fn write(&self, writer: &mut $crate::protocol::writer::Writer) {
                writer.u8(self.code());
            }
        }
    };
}
pub(super) use coded_enum;

coded_enum! {
    /// The state of a node that a style applies to. When more than one is true, the later one of this
    /// order wins, as in GPUI: `Base`, `InFocus`, `Focus`, `FocusVisible`, `Hover`, `DragOver`,
    /// `Active`.
    StyleState (StyleState) {
        /// Always.
        Base = 0,
        /// While the mouse is over the node.
        Hover = 1,
        /// While a mouse button is down that went down over the node.
        Active = 2,
        /// While the node has the focus, or is inside a node that has it.
        InFocus = 3,
        /// While the node has the focus.
        Focus = 4,
        /// While the node has the focus and the last input came from the keyboard.
        FocusVisible = 5,
        /// While something is dragged over the node that it accepts. GPUI uses no hover style during a drag.
        DragOver = 6,
    }
}

coded_enum! {
    /// How an element puts its children in its area.
    Display (Display) {
        Block = 0,
        Flex = 1,
        /// The element and its children do not show and take no space.
        None = 2,
    }
}

coded_enum! {
    /// The direction of the main axis of a flex container.
    FlexDirection (FlexDirection) {
        Row = 0,
        Column = 1,
        RowReverse = 2,
        ColumnReverse = 3,
    }
}

coded_enum! {
    /// If the items of a flex container can go to more than one line.
    FlexWrap (FlexWrap) {
        NoWrap = 0,
        Wrap = 1,
        WrapReverse = 2,
    }
}

coded_enum! {
    /// How items are aligned on the cross axis.
    AlignItems (AlignItems) {
        Start = 0,
        End = 1,
        FlexStart = 2,
        FlexEnd = 3,
        Center = 4,
        Baseline = 5,
        Stretch = 6,
    }
}

coded_enum! {
    /// How the space around lines (cross axis) or items (main axis) is divided.
    AlignContent (AlignContent) {
        Start = 0,
        End = 1,
        FlexStart = 2,
        FlexEnd = 3,
        Center = 4,
        Stretch = 5,
        SpaceBetween = 6,
        SpaceEvenly = 7,
        SpaceAround = 8,
    }
}

coded_enum! {
    /// How the mouse pointer looks over an element.
    CursorStyle (CursorStyle) {
        Arrow = 0,
        IBeam = 1,
        Crosshair = 2,
        ClosedHand = 3,
        OpenHand = 4,
        PointingHand = 5,
        ResizeLeft = 6,
        ResizeRight = 7,
        ResizeLeftRight = 8,
        ResizeUp = 9,
        ResizeDown = 10,
        ResizeUpDown = 11,
        ResizeUpLeftDownRight = 12,
        ResizeUpRightDownLeft = 13,
        ResizeColumn = 14,
        ResizeRow = 15,
        IBeamCursorForVerticalLayout = 16,
        OperationNotAllowed = 17,
        DragLink = 18,
        DragCopy = 19,
        ContextualMenu = 20,
    }
}

coded_enum! {
    /// What happens with content that is larger than its element.
    Overflow (Overflow) {
        Visible = 0,
        Clip = 1,
        Hidden = 2,
        /// A person can scroll it.
        Scroll = 3,
    }
}

/// A color with 8 bits for each channel. An `alpha` of 255 is opaque.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Color {
    pub red: u8,
    pub green: u8,
    pub blue: u8,
    pub alpha: u8,
}

impl Read for Color {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(Self {
            red: reader.u8()?,
            green: reader.u8()?,
            blue: reader.u8()?,
            alpha: reader.u8()?,
        })
    }
}

/// A length that does not depend on the size of the parent.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum AbsoluteLength {
    InPixels(Pixels),
    InRems(Rems),
}

/// A length that has a value: an absolute length, or a part of the size of the parent.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum DefiniteLength {
    Absolute(AbsoluteLength),
    Relative(Fraction),
}

/// A length that has a value, or that the layout calculates.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Length {
    Definite(DefiniteLength),
    Auto,
}

/// The first byte of a length. It says what the number after it is.
mod unit {
    pub const PIXELS: u8 = 0;
    pub const REMS: u8 = 1;
    pub const FRACTION: u8 = 2;
    /// No number follows.
    pub const AUTO: u8 = 3;
}

// Each type accepts its own units and gives the other units to the type inside it. So the unit is
// already read when a `with_unit` function gets it, and `position` is the position of the unit.

impl AbsoluteLength {
    fn with_unit(unit: u8, position: usize, reader: &mut Reader<'_>) -> Result<Self> {
        match unit {
            unit::PIXELS => Pixels::read(reader).map(Self::InPixels),
            unit::REMS => Rems::read(reader).map(Self::InRems),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::LengthUnit,
                code: u32::from(code),
                position,
            }),
        }
    }
}

impl DefiniteLength {
    fn with_unit(unit: u8, position: usize, reader: &mut Reader<'_>) -> Result<Self> {
        match unit {
            unit::FRACTION => Fraction::read(reader).map(Self::Relative),
            _ => AbsoluteLength::with_unit(unit, position, reader).map(Self::Absolute),
        }
    }
}

impl Length {
    fn with_unit(unit: u8, position: usize, reader: &mut Reader<'_>) -> Result<Self> {
        match unit {
            unit::AUTO => Ok(Self::Auto),
            _ => DefiniteLength::with_unit(unit, position, reader).map(Self::Definite),
        }
    }
}

macro_rules! read_length {
    ($($name:ident),*) => {$(
        impl Read for $name {
            fn read(reader: &mut Reader<'_>) -> Result<Self> {
                let position = reader.position();
                let unit = reader.u8()?;
                $name::with_unit(unit, position, reader)
            }
        }
    )*};
}

read_length!(AbsoluteLength, DefiniteLength, Length);

/// Makes the enum of the properties, the enum of their names, and the decoder.
macro_rules! style_properties {
    ($($name:ident = $code:literal: $value:ident,)*) => {
        /// One property of a style with its value.
        #[derive(Debug, Clone, Copy, PartialEq)]
        pub enum StyleProperty {
            $($name($value),)*
        }

        coded_enum! {
            /// The name of a property of a style.
            StylePropertyName (StyleProperty) {
                $($name = $code,)*
            }
        }

        impl StyleProperty {
            pub fn name(&self) -> StylePropertyName {
                match self {
                    $(StyleProperty::$name(_) => StylePropertyName::$name,)*
                }
            }
        }

        impl Read for StyleProperty {
            fn read(reader: &mut Reader<'_>) -> Result<Self> {
                match StylePropertyName::read(reader)? {
                    $(StylePropertyName::$name => $value::read(reader).map(StyleProperty::$name),)*
                }
            }
        }

        #[cfg(any(test, feature = "test-support"))]
        impl Write for StyleProperty {
            fn write(&self, writer: &mut Writer) {
                self.name().write(writer);
                match self {
                    $(StyleProperty::$name(value) => value.write(writer),)*
                }
            }
        }

        /// Gives each property with a value that `proptest` selects.
        #[cfg(test)]
        pub(crate) fn any_style_property() -> impl proptest::strategy::Strategy<Value = StyleProperty> {
            use proptest::prelude::*;
            proptest::strategy::Union::new([
                $(any::<$value>().prop_map(StyleProperty::$name).boxed(),)*
            ])
        }
    };
}

style_properties! {
    Display = 1: Display,
    FlexDirection = 2: FlexDirection,
    FlexWrap = 3: FlexWrap,
    FlexGrow = 4: FlexFactor,
    FlexShrink = 5: FlexFactor,
    FlexBasis = 6: Length,
    AlignItems = 7: AlignItems,
    AlignSelf = 8: AlignItems,
    AlignContent = 9: AlignContent,
    JustifyContent = 10: AlignContent,
    Width = 11: Length,
    Height = 12: Length,
    MinWidth = 13: Length,
    MinHeight = 14: Length,
    MaxWidth = 15: Length,
    MaxHeight = 16: Length,
    PaddingTop = 17: DefiniteLength,
    PaddingRight = 18: DefiniteLength,
    PaddingBottom = 19: DefiniteLength,
    PaddingLeft = 20: DefiniteLength,
    MarginTop = 21: Length,
    MarginRight = 22: Length,
    MarginBottom = 23: Length,
    MarginLeft = 24: Length,
    ColumnGap = 25: DefiniteLength,
    RowGap = 26: DefiniteLength,
    BorderTopWidth = 27: AbsoluteLength,
    BorderRightWidth = 28: AbsoluteLength,
    BorderBottomWidth = 29: AbsoluteLength,
    BorderLeftWidth = 30: AbsoluteLength,
    TopLeftRadius = 31: AbsoluteLength,
    TopRightRadius = 32: AbsoluteLength,
    BottomRightRadius = 33: AbsoluteLength,
    BottomLeftRadius = 34: AbsoluteLength,
    Background = 35: Color,
    BorderColor = 36: Color,
    TextColor = 37: Color,
    TextSize = 38: AbsoluteLength,
    Opacity = 39: Opacity,
    Cursor = 40: CursorStyle,
    OverflowX = 41: Overflow,
    OverflowY = 42: Overflow,
}

/// The fewest bytes that a [`StyleProperty`] can have: its name and a value of 1 byte.
pub(super) const MIN_STYLE_PROPERTY_SIZE: usize = 2;
