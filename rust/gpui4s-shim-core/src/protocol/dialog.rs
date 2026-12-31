#[cfg(any(test, feature = "test-support"))]
use super::error::{CodeKind, ProtocolError};
use super::number::{FileId, FileSize};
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

coded_enum! {
    /// What a person selected or dropped.
    FileKind (FileKind) {
        File = 0,
        Folder = 1,
    }
}

/// How the app finds a file again.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum FilePlace {
    Path {
        path: String,
    },
    /// A browser gives the name and the content, and no path.
    Browser {
        id: FileId,
        name: String,
    },
}

/// The first byte of a [`FilePlace`].
mod file_place {
    pub const PATH: u8 = 0;
    pub const BROWSER: u8 = 1;
}

/// A file or a folder that a person selected in a dialog or dropped on the window.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PickedFile {
    pub place: FilePlace,
    /// 0 for a folder.
    pub size: FileSize,
    pub kind: FileKind,
}

/// The answer to a file dialog. `T` is what a person can select.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DialogResult<T> {
    /// The person closed the dialog with no selection.
    Cancelled,
    Chosen {
        items: Vec<T>,
    },
    /// The platform does not have this dialog, for example a browser for folders.
    Unavailable,
    /// A path is not valid Unicode. `path` has a replacement character for each wrong part.
    NotUnicode {
        path: String,
    },
    /// The platform could not show the dialog. `message` is its text.
    Failed {
        message: String,
    },
    /// The browser refused the dialog, because the person did not click or press a key shortly before.
    NotAllowed,
}

/// The answer to a dialog for folders and to one for the place of a new file.
pub type PathsResult = DialogResult<String>;

/// The answer to a dialog for files.
pub type FilesResult = DialogResult<PickedFile>;

/// The first byte of a [`DialogResult`].
mod paths_result {
    pub const CANCELLED: u8 = 0;
    pub const CHOSEN: u8 = 1;
    pub const UNAVAILABLE: u8 = 2;
    pub const NOT_UNICODE: u8 = 3;
    pub const FAILED: u8 = 4;
    pub const NOT_ALLOWED: u8 = 5;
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

impl Write for FilePlace {
    fn write(&self, writer: &mut Writer) {
        match self {
            FilePlace::Path { path } => {
                writer.u8(file_place::PATH);
                writer.string(path);
            }
            FilePlace::Browser { id, name } => {
                writer.u8(file_place::BROWSER);
                id.write(writer);
                writer.string(name);
            }
        }
    }
}

impl Write for PickedFile {
    fn write(&self, writer: &mut Writer) {
        self.place.write(writer);
        self.size.write(writer);
        self.kind.write(writer);
    }
}

impl<T: Write> Write for DialogResult<T> {
    fn write(&self, writer: &mut Writer) {
        match self {
            DialogResult::Cancelled => writer.u8(paths_result::CANCELLED),
            DialogResult::Chosen { items } => {
                writer.u8(paths_result::CHOSEN);
                writer.list(items);
            }
            DialogResult::Unavailable => writer.u8(paths_result::UNAVAILABLE),
            DialogResult::NotUnicode { path } => {
                writer.u8(paths_result::NOT_UNICODE);
                writer.string(path);
            }
            DialogResult::Failed { message } => {
                writer.u8(paths_result::FAILED);
                writer.string(message);
            }
            DialogResult::NotAllowed => writer.u8(paths_result::NOT_ALLOWED),
        }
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
impl Read for FilePlace {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        match reader.u8()? {
            file_place::PATH => Ok(FilePlace::Path {
                path: reader.string()?,
            }),
            file_place::BROWSER => Ok(FilePlace::Browser {
                id: FileId::read(reader)?,
                name: reader.string()?,
            }),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::FilePlace,
                code: u32::from(code),
                position,
            }),
        }
    }
}

#[cfg(any(test, feature = "test-support"))]
impl Read for PickedFile {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(PickedFile {
            place: FilePlace::read(reader)?,
            size: FileSize::read(reader)?,
            kind: FileKind::read(reader)?,
        })
    }
}

/// The smallest number of bytes of a [`PickedFile`]: a path with no character.
#[cfg(any(test, feature = "test-support"))]
pub(super) const MIN_FILE_BYTES: usize = 14;

#[cfg(any(test, feature = "test-support"))]
pub(super) fn read_paths_result(reader: &mut Reader<'_>) -> Result<PathsResult> {
    read_result(reader, 4)
}

#[cfg(any(test, feature = "test-support"))]
pub(super) fn read_files_result(reader: &mut Reader<'_>) -> Result<FilesResult> {
    read_result(reader, MIN_FILE_BYTES)
}

/// `min_bytes` is the smallest number of bytes of an item.
#[cfg(any(test, feature = "test-support"))]
fn read_result<T: Read>(reader: &mut Reader<'_>, min_bytes: usize) -> Result<DialogResult<T>> {
    let position = reader.position();
    match reader.u8()? {
        paths_result::CANCELLED => Ok(DialogResult::Cancelled),
        paths_result::CHOSEN => Ok(DialogResult::Chosen {
            items: reader.list(min_bytes)?,
        }),
        paths_result::UNAVAILABLE => Ok(DialogResult::Unavailable),
        paths_result::NOT_UNICODE => Ok(DialogResult::NotUnicode {
            path: reader.string()?,
        }),
        paths_result::FAILED => Ok(DialogResult::Failed {
            message: reader.string()?,
        }),
        paths_result::NOT_ALLOWED => Ok(DialogResult::NotAllowed),
        code => Err(ProtocolError::UnknownCode {
            kind: CodeKind::PathsResult,
            code: u32::from(code),
            position,
        }),
    }
}
