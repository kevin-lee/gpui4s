use super::number::Millis;
use super::reader::{Read, Reader, Result};
use super::style::{MIN_STYLE_PROPERTY_SIZE, StyleProperty, coded_enum};
#[cfg(any(test, feature = "test-support"))]
use super::writer::{Write, Writer};

coded_enum! {
    /// How fast a value changes between the start and the end of a movement.
    Easing (Easing) {
        /// With the same speed.
        Linear = 0,
        /// Slow at the start.
        EaseIn = 1,
        /// Slow at the end.
        EaseOut = 2,
        /// Slow at the start and at the end.
        EaseInOut = 3,
    }
}

coded_enum! {
    /// How often an animation runs.
    Repeat (Repeat) {
        /// One time. The node then keeps the values of the end.
        Once = 0,
        /// Again and again from the start.
        Loop = 1,
        /// To the end, back to the start, and so on.
        Alternate = 2,
    }
}

/// How a changed value of the style of a node moves to its new value.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Transition {
    pub duration: Millis,
    pub easing: Easing,
}

/// A movement that starts when the node shows for the first time.
#[derive(Debug, Clone, PartialEq)]
pub struct Animation {
    pub from: Vec<StyleProperty>,
    pub to: Vec<StyleProperty>,
    pub duration: Millis,
    pub easing: Easing,
    pub repeat: Repeat,
}

impl Read for Transition {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(Transition {
            duration: Millis::read(reader)?,
            easing: Easing::read(reader)?,
        })
    }
}

impl Read for Animation {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(Animation {
            from: reader.list(MIN_STYLE_PROPERTY_SIZE)?,
            to: reader.list(MIN_STYLE_PROPERTY_SIZE)?,
            duration: Millis::read(reader)?,
            easing: Easing::read(reader)?,
            repeat: Repeat::read(reader)?,
        })
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for Transition {
    fn write(&self, writer: &mut Writer) {
        self.duration.write(writer);
        self.easing.write(writer);
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for Animation {
    fn write(&self, writer: &mut Writer) {
        writer.list(&self.from);
        writer.list(&self.to);
        self.duration.write(writer);
        self.easing.write(writer);
        self.repeat.write(writer);
    }
}
