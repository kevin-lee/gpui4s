use std::sync::Arc;

use super::error::{CodeKind, ProtocolError};
use super::reader::{Read, Reader, Result};
use super::style::coded_enum;

coded_enum! {
    /// How the bytes of an image are written.
    ImageFormat (ImageFormat) {
        Png = 0,
        Jpeg = 1,
        Webp = 2,
        Gif = 3,
        Svg = 4,
        Bmp = 5,
        Tiff = 6,
        Ico = 7,
        /// The formats with the file extensions `pbm`, `ppm` and `pgm`.
        Pnm = 8,
    }
}

coded_enum! {
    /// How an image gets the size of its element.
    ObjectFit (ObjectFit) {
        /// The image fills the element, and its shape can change.
        Fill = 0,
        /// The whole image shows, as large as possible.
        Contain = 1,
        /// The image fills the element, and the parts outside do not show.
        Cover = 2,
        /// As `Contain`, but never larger than the image itself.
        ScaleDown = 3,
        /// The image has its own size, from the top left corner of the element.
        None = 4,
    }
}

coded_enum! {
    /// The colors of an image.
    ImageColors (ImageColors) {
        Original = 0,
        Grayscale = 1,
    }
}

/// How an image looks in its element. The default is the one of GPUI.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ImageStyle {
    pub object_fit: ObjectFit,
    pub colors: ImageColors,
}

impl Default for ImageStyle {
    fn default() -> Self {
        Self {
            object_fit: ObjectFit::Contain,
            colors: ImageColors::Original,
        }
    }
}

impl Read for ImageStyle {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        Ok(Self {
            object_fit: ObjectFit::read(reader)?,
            colors: ImageColors::read(reader)?,
        })
    }
}

/// Where the content of an image comes from. A copy is cheap, because it shares the bytes.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ImageSource {
    Bytes {
        format: ImageFormat,
        bytes: Arc<[u8]>,
    },
    /// An address, which the shim loads.
    Uri { uri: Arc<str> },
}

/// The first byte of an [`ImageSource`].
pub(super) mod image_source {
    pub const BYTES: u8 = 0;
    pub const URI: u8 = 1;
}

impl Read for ImageSource {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        match reader.u8()? {
            image_source::BYTES => Ok(ImageSource::Bytes {
                format: ImageFormat::read(reader)?,
                bytes: reader.bytes()?.into(),
            }),
            image_source::URI => Ok(ImageSource::Uri {
                uri: reader.string()?.into(),
            }),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::ImageSource,
                code: u32::from(code),
                position,
            }),
        }
    }
}
