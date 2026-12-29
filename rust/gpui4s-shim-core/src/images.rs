//! Loads the images of the retained tree, and draws the shapes of SVG images.
//!
//! GPUI loads an image on another thread, one time for each image ID, and keeps the result until the
//! shim releases it. So all nodes with the same image share its decoded pixels.

use std::hash::{Hash, Hasher};
use std::sync::Arc;

use gpui::{
    App, Asset, Bounds, Image, ImageAssetLoader, ImageCacheError, Pixels, RenderImage, Resource,
    SharedString, TransformationMatrix, Window,
};

use crate::protocol::{ImageFormat, ImageId, ImageSource};

/// An image of the retained tree. The ID alone names it, because Scala never uses an ID again.
#[derive(Clone)]
pub(crate) struct ImageRequest {
    pub id: ImageId,
    pub source: ImageSource,
}

impl Hash for ImageRequest {
    fn hash<H: Hasher>(&self, state: &mut H) {
        self.id.hash(state);
    }
}

/// Decodes the bytes of an image, or loads its address first. GPUI caches a failure too.
pub(crate) enum ImageLoader {}

impl Asset for ImageLoader {
    type Source = ImageRequest;
    type Output = Result<Arc<RenderImage>, SharedString>;

    fn load(
        request: Self::Source,
        cx: &mut App,
    ) -> impl Future<Output = Self::Output> + Send + 'static {
        let svg_renderer = cx.svg_renderer();
        let work = match request.source {
            ImageSource::Bytes { format, bytes } => Err((format, bytes)),
            ImageSource::Uri { uri } => {
                let uri = SharedString::from(uri).into();
                Ok(ImageAssetLoader::load(Resource::Uri(uri), cx))
            }
        };
        async move {
            match work {
                Ok(download) => download.await.map_err(|error| reason(&error).into()),
                Err((format, bytes)) => Image::from_bytes(gpui_format(format), bytes.to_vec())
                    .to_image_data(svg_renderer)
                    .map_err(|error| format!("{error:#}").into()),
            }
        }
    }
}

/// The text of `ImageCacheError` has only the first part of a longer error.
fn reason(error: &ImageCacheError) -> String {
    match error {
        ImageCacheError::Other(error) => format!("{error:#}"),
        _ => error.to_string(),
    }
}

fn gpui_format(format: ImageFormat) -> gpui::ImageFormat {
    match format {
        ImageFormat::Png => gpui::ImageFormat::Png,
        ImageFormat::Jpeg => gpui::ImageFormat::Jpeg,
        ImageFormat::Webp => gpui::ImageFormat::Webp,
        ImageFormat::Gif => gpui::ImageFormat::Gif,
        ImageFormat::Svg => gpui::ImageFormat::Svg,
        ImageFormat::Bmp => gpui::ImageFormat::Bmp,
        ImageFormat::Tiff => gpui::ImageFormat::Tiff,
        ImageFormat::Ico => gpui::ImageFormat::Ico,
        ImageFormat::Pnm => gpui::ImageFormat::Pnm,
    }
}

/// Forgets the decoded pixels, and stops a download that is not done.
pub(crate) fn release(id: ImageId, source: ImageSource, cx: &mut App) {
    cx.remove_asset::<ImageLoader>(&ImageRequest { id, source });
}

/// Paints the shape of an SVG image in the text color. GPUI keeps the shape for each size.
///
/// The element `svg` of GPUI hashes and copies the bytes for each frame, and it paints nothing when
/// the element has no text color of its own. This function uses the ID as the name of the shape, and
/// the color can come from an element around it.
pub(crate) fn paint_svg(
    id: ImageId,
    bytes: &[u8],
    bounds: Bounds<Pixels>,
    window: &mut Window,
    cx: &App,
) -> Result<(), String> {
    let color = window.text_style().color;
    let name = SharedString::from(format!("gpui4s-image-{}", id.0));
    window
        .paint_svg(
            bounds,
            name,
            Some(bytes),
            TransformationMatrix::unit(),
            color,
            cx,
        )
        .map_err(|error| format!("{error:#}"))
}

#[cfg(test)]
mod tests {
    use gpui::private::anyhow::Error;

    use super::*;

    #[test]
    fn the_reason_has_each_part_of_an_error() {
        let error = Error::msg("the server does not answer").context("no image");
        let expected = "no image: the server does not answer";
        assert_eq!(reason(&ImageCacheError::from(error)), expected);
    }
}
