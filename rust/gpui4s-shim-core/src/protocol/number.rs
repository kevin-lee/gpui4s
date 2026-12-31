use super::error::NumberKind;
use super::reader::{Read, Reader, Result};
use super::writer::{Write, Writer};

/// The ID of a node of the retained tree. Scala makes it, as a `Long` with the same 64 bits.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct NodeId(pub u64);

/// The ID of a window. Scala makes it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct WindowId(pub u64);

/// The ID of an image. Scala makes it, and never uses it again for a different image.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct ImageId(pub u64);

/// The number of the last change of a text field that a message knows. It starts with 0, and the shim
/// adds 1 for each change that a person makes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Default)]
pub struct TextRevision(pub u64);

/// The ID of a question to the shim. Scala makes it, and the answer has it too.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct RequestId(pub u64);

/// The ID of a file that a person selected or dropped in a browser. The page makes it, because a browser gives
/// no path.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct FileId(pub u64);

/// The size of a file in bytes. A `Long` of Scala has it, so it is at most `i64::MAX`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct FileSize(u64);

impl FileSize {
    pub const MAX: u64 = i64::MAX as u64;

    pub fn new(value: u64) -> Option<Self> {
        (value <= Self::MAX).then_some(Self(value))
    }

    pub fn value(self) -> u64 {
        self.0
    }
}

impl Read for FileSize {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        Self::new(reader.u64()?).ok_or_else(|| Reader::out_of_range(NumberKind::FileSize, position))
    }
}

impl Write for FileSize {
    fn write(&self, writer: &mut Writer) {
        writer.u64(self.0);
    }
}

macro_rules! id_codec {
    ($($name:ident),*) => {$(
        impl Read for $name {
            fn read(reader: &mut Reader<'_>) -> Result<Self> {
                reader.u64().map($name)
            }
        }

        impl Write for $name {
            fn write(&self, writer: &mut Writer) {
                writer.u64(self.0);
            }
        }
    )*};
}

id_codec!(NodeId, WindowId, ImageId, TextRevision, RequestId, FileId);

/// Makes a type for the `f32` values that `$accepts` accepts. NaN and infinity are never valid.
macro_rules! finite_number {
    ($(#[$doc:meta])* $name:ident, $accepts:expr) => {
        $(#[$doc])*
        #[derive(Debug, Clone, Copy, PartialEq)]
        pub struct $name(f32);

        impl $name {
            pub fn new(value: f32) -> Option<Self> {
                let accepts: fn(f32) -> bool = $accepts;
                (value.is_finite() && accepts(value)).then_some(Self(value))
            }

            pub fn value(self) -> f32 {
                self.0
            }
        }

        impl Read for $name {
            fn read(reader: &mut Reader<'_>) -> Result<Self> {
                let position = reader.position();
                Self::new(reader.f32()?)
                    .ok_or_else(|| Reader::out_of_range(NumberKind::$name, position))
            }
        }

        impl Write for $name {
            fn write(&self, writer: &mut Writer) {
                writer.f32(self.0);
            }
        }
    };
}

finite_number!(
    /// A length in pixels.
    Pixels,
    |_| true
);
finite_number!(
    /// A length that is relative to the font size of the root element.
    Rems,
    |_| true
);
finite_number!(
    /// A part of the size of the parent. 1 is the full size.
    Fraction,
    |_| true
);
finite_number!(
    /// How much an item of a flex container grows or shrinks. It is 0 or more.
    FlexFactor,
    |value| value >= 0.0
);
finite_number!(
    /// How much of an element shows. 0 is invisible, and 1 is opaque.
    Opacity,
    |value| (0.0..=1.0).contains(&value)
);
finite_number!(
    /// A number of text lines, which a mouse wheel scrolls.
    Lines,
    |_| true
);

impl Pixels {
    pub const ZERO: Self = Self(0.0);
}

/// Makes a type for the numbers from 0 to `i32::MAX`, which a Scala `Int` can have too.
macro_rules! non_negative_int {
    ($(#[$doc:meta])* $name:ident) => {
        $(#[$doc])*
        #[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
        pub struct $name(u32);

        impl $name {
            /// The largest number that a Scala `Int` can have.
            pub const MAX: u32 = i32::MAX as u32;

            pub fn new(value: u32) -> Option<Self> {
                (value <= Self::MAX).then_some(Self(value))
            }

            pub fn value(self) -> u32 {
                self.0
            }
        }

        impl Read for $name {
            fn read(reader: &mut Reader<'_>) -> Result<Self> {
                let position = reader.position();
                Self::new(reader.u32()?)
                    .ok_or_else(|| Reader::out_of_range(NumberKind::$name, position))
            }
        }

        impl Write for $name {
            fn write(&self, writer: &mut Writer) {
                writer.u32(self.0);
            }
        }
    };
}

non_negative_int!(
    /// The place of a node in the list of children of its parent. The first child has 0.
    ChildIndex
);
non_negative_int!(
    /// The number of clicks that follow each other. A double click has 2.
    ClickCount
);
non_negative_int!(
    /// The place of a row in a virtual list. The first row has 0.
    RowIndex
);
non_negative_int!(
    /// A number of rows of a virtual list.
    RowCount
);
non_negative_int!(
    /// A time in milliseconds.
    Millis
);
