#[cfg(any(test, feature = "test-support"))]
use super::error::{CodeKind, ProtocolError};
use super::reader::{Read, Reader, Result};
use super::style::coded_enum;
use super::writer::{Write, Writer};

coded_enum! {
    /// What a person can select in a dialog.
    PathKind (PathKind) {
        Files = 0,
        Folders = 1,
    }
}

coded_enum! {
    /// How many files or folders a person can select.
    PathCount (PathCount) {
        One = 0,
        Many = 1,
    }
}

/// What the dialog that opens files or folders lets a person do.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OpenOptions {
    pub count: PathCount,
    /// The label of the button that ends the dialog. `None` gives the one of the platform.
    pub button_label: Option<String>,
}

/// What the dialog for the place of a new file shows first.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SaveOptions {
    pub folder: Option<String>,
    pub name: Option<String>,
}

/// The answer to a file dialog.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PathsResult {
    /// The person closed the dialog with no selection.
    Cancelled,
    Chosen {
        paths: Vec<String>,
    },
    /// The platform has no file dialogs, for example a browser.
    Unavailable,
    /// A path is not valid Unicode. `path` has a replacement character for each wrong part.
    NotUnicode {
        path: String,
    },
    /// The platform could not show the dialog. `message` is its text.
    Failed {
        message: String,
    },
}

/// The first byte of a [`PathsResult`].
mod paths_result {
    pub const CANCELLED: u8 = 0;
    pub const CHOSEN: u8 = 1;
    pub const UNAVAILABLE: u8 = 2;
    pub const NOT_UNICODE: u8 = 3;
    pub const FAILED: u8 = 4;
}

impl Read for OpenOptions {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(OpenOptions {
            count: PathCount::read(reader)?,
            button_label: Read::read(reader)?,
        })
    }
}

impl Read for SaveOptions {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(SaveOptions {
            folder: Read::read(reader)?,
            name: Read::read(reader)?,
        })
    }
}

impl Write for PathsResult {
    fn write(&self, writer: &mut Writer) {
        match self {
            PathsResult::Cancelled => writer.u8(paths_result::CANCELLED),
            PathsResult::Chosen { paths } => {
                writer.u8(paths_result::CHOSEN);
                write_paths(paths, writer);
            }
            PathsResult::Unavailable => writer.u8(paths_result::UNAVAILABLE),
            PathsResult::NotUnicode { path } => {
                writer.u8(paths_result::NOT_UNICODE);
                writer.string(path);
            }
            PathsResult::Failed { message } => {
                writer.u8(paths_result::FAILED);
                writer.string(message);
            }
        }
    }
}

pub(super) fn write_paths(paths: &[String], writer: &mut Writer) {
    writer.length(paths.len());
    for path in paths {
        writer.string(path);
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for OpenOptions {
    fn write(&self, writer: &mut Writer) {
        self.count.write(writer);
        self.button_label.write(writer);
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Write for SaveOptions {
    fn write(&self, writer: &mut Writer) {
        self.folder.write(writer);
        self.name.write(writer);
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Read for PathsResult {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        match reader.u8()? {
            paths_result::CANCELLED => Ok(PathsResult::Cancelled),
            paths_result::CHOSEN => Ok(PathsResult::Chosen {
                paths: reader.list(4)?,
            }),
            paths_result::UNAVAILABLE => Ok(PathsResult::Unavailable),
            paths_result::NOT_UNICODE => Ok(PathsResult::NotUnicode {
                path: reader.string()?,
            }),
            paths_result::FAILED => Ok(PathsResult::Failed {
                message: reader.string()?,
            }),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::PathsResult,
                code: u32::from(code),
                position,
            }),
        }
    }
}
