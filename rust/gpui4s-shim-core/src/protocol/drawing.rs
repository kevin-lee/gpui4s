use super::error::{CodeKind, ProtocolError};
use super::event::Position;
use super::number::Pixels;
use super::reader::{Read, Reader, Result};
use super::style::{AbsoluteLength, Color, coded_enum};
#[cfg(any(test, feature = "test-support"))]
use super::writer::{Write, Writer};

coded_enum! {
    /// Which part of a text in a canvas is at its place.
    TextAlign (TextAlign) {
        Start = 0,
        Center = 1,
        End = 2,
    }
}

coded_enum! {
    /// Which one of the 2 arcs between 2 points a path uses.
    ArcSize (ArcSize) {
        /// Not more than half of the circle.
        Small = 0,
        /// Not less than half of the circle.
        Large = 1,
    }
}

coded_enum! {
    /// The direction in which a path goes along an arc.
    ArcDirection (ArcDirection) {
        Clockwise = 0,
        Counterclockwise = 1,
    }
}

/// A part of a path. It starts at the end of the one before it.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum PathStep {
    /// Starts a new part of the path, with no line to it.
    MoveTo(Position),
    LineTo(Position),
    CurveTo {
        end: Position,
        control: Position,
    },
    CubicTo {
        end: Position,
        first_control: Position,
        second_control: Position,
    },
    ArcTo {
        end: Position,
        radius: Pixels,
        size: ArcSize,
        direction: ArcDirection,
    },
    /// A line to the start of this part of the path.
    Close,
}

/// The line around a rectangle. It is inside the rectangle.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Border {
    pub width: Pixels,
    pub color: Color,
}

/// One thing that a canvas shows. The place 0, 0 is the top left corner of the canvas.
#[derive(Debug, Clone, PartialEq)]
pub enum Paint {
    Rectangle {
        origin: Position,
        width: Pixels,
        height: Pixels,
        radius: Pixels,
        background: Option<Color>,
        border: Option<Border>,
    },
    Fill {
        path: Vec<PathStep>,
        color: Color,
    },
    Stroke {
        path: Vec<PathStep>,
        width: Pixels,
        color: Color,
    },
    /// One line of text. `None` is the size and the color of the text of the element.
    Text {
        content: String,
        /// The top of the line.
        position: Position,
        align: TextAlign,
        size: Option<AbsoluteLength>,
        color: Option<Color>,
    },
}

/// The fewest bytes of a [`Paint`]: a filled path with no step.
pub(super) const MIN_PAINT_SIZE: usize = 9;

/// The first byte of a [`Paint`].
mod paint_code {
    pub const RECTANGLE: u8 = 0;
    pub const FILL: u8 = 1;
    pub const STROKE: u8 = 2;
    pub const TEXT: u8 = 3;
}

/// The first byte of a [`PathStep`].
mod step_code {
    pub const MOVE_TO: u8 = 0;
    pub const LINE_TO: u8 = 1;
    pub const CURVE_TO: u8 = 2;
    pub const CUBIC_TO: u8 = 3;
    pub const ARC_TO: u8 = 4;
    pub const CLOSE: u8 = 5;
}

impl Read for Border {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(Border {
            width: Pixels::read(reader)?,
            color: Color::read(reader)?,
        })
    }
}

impl Read for PathStep {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        match reader.u8()? {
            step_code::MOVE_TO => Position::read(reader).map(PathStep::MoveTo),
            step_code::LINE_TO => Position::read(reader).map(PathStep::LineTo),
            step_code::CURVE_TO => Ok(PathStep::CurveTo {
                end: Position::read(reader)?,
                control: Position::read(reader)?,
            }),
            step_code::CUBIC_TO => Ok(PathStep::CubicTo {
                end: Position::read(reader)?,
                first_control: Position::read(reader)?,
                second_control: Position::read(reader)?,
            }),
            step_code::ARC_TO => Ok(PathStep::ArcTo {
                end: Position::read(reader)?,
                radius: Pixels::read(reader)?,
                size: ArcSize::read(reader)?,
                direction: ArcDirection::read(reader)?,
            }),
            step_code::CLOSE => Ok(PathStep::Close),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::PathStep,
                code: u32::from(code),
                position,
            }),
        }
    }
}

impl Read for Paint {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        match reader.u8()? {
            paint_code::RECTANGLE => Ok(Paint::Rectangle {
                origin: Position::read(reader)?,
                width: Pixels::read(reader)?,
                height: Pixels::read(reader)?,
                radius: Pixels::read(reader)?,
                background: Read::read(reader)?,
                border: Read::read(reader)?,
            }),
            paint_code::FILL => Ok(Paint::Fill {
                path: reader.list(1)?,
                color: Color::read(reader)?,
            }),
            paint_code::STROKE => Ok(Paint::Stroke {
                path: reader.list(1)?,
                width: Pixels::read(reader)?,
                color: Color::read(reader)?,
            }),
            paint_code::TEXT => Ok(Paint::Text {
                content: reader.string()?,
                position: Position::read(reader)?,
                align: TextAlign::read(reader)?,
                size: Read::read(reader)?,
                color: Read::read(reader)?,
            }),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::Paint,
                code: u32::from(code),
                position,
            }),
        }
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for Border {
    fn write(&self, writer: &mut Writer) {
        self.width.write(writer);
        self.color.write(writer);
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for PathStep {
    fn write(&self, writer: &mut Writer) {
        match self {
            PathStep::MoveTo(position) => {
                writer.u8(step_code::MOVE_TO);
                position.write(writer);
            }
            PathStep::LineTo(position) => {
                writer.u8(step_code::LINE_TO);
                position.write(writer);
            }
            PathStep::CurveTo { end, control } => {
                writer.u8(step_code::CURVE_TO);
                end.write(writer);
                control.write(writer);
            }
            PathStep::CubicTo {
                end,
                first_control,
                second_control,
            } => {
                writer.u8(step_code::CUBIC_TO);
                end.write(writer);
                first_control.write(writer);
                second_control.write(writer);
            }
            PathStep::ArcTo {
                end,
                radius,
                size,
                direction,
            } => {
                writer.u8(step_code::ARC_TO);
                end.write(writer);
                radius.write(writer);
                size.write(writer);
                direction.write(writer);
            }
            PathStep::Close => writer.u8(step_code::CLOSE),
        }
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for Paint {
    fn write(&self, writer: &mut Writer) {
        match self {
            Paint::Rectangle {
                origin,
                width,
                height,
                radius,
                background,
                border,
            } => {
                writer.u8(paint_code::RECTANGLE);
                origin.write(writer);
                width.write(writer);
                height.write(writer);
                radius.write(writer);
                background.write(writer);
                border.write(writer);
            }
            Paint::Fill { path, color } => {
                writer.u8(paint_code::FILL);
                writer.list(path);
                color.write(writer);
            }
            Paint::Stroke { path, width, color } => {
                writer.u8(paint_code::STROKE);
                writer.list(path);
                width.write(writer);
                color.write(writer);
            }
            Paint::Text {
                content,
                position,
                align,
                size,
                color,
            } => {
                writer.u8(paint_code::TEXT);
                writer.string(content);
                position.write(writer);
                align.write(writer);
                size.write(writer);
                color.write(writer);
            }
        }
    }
}
