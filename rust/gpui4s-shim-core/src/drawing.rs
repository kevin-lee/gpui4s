//! A canvas: an element whose content is a list of rectangles, paths and texts from Scala.
//!
//! The list depends on the size of the canvas, and GPUI knows the size only while it draws. So the shim
//! asks Scala there when the size changed, and paints the answer in the same frame.

use std::rc::Rc;

use gpui::{
    AnyElement, App, BorderStyle, Bounds, ContentMask, Corners, IntoElement, PathBuilder, Pixels,
    Point, Styled, TextAlign as GpuiAlign, TextRun, Window, canvas, point, px, quad, size,
};

use crate::element::{EventSink, absolute, color};
use crate::protocol::{self, ArcDirection, ArcSize, NodeId, Paint, PathStep, Position, TextAlign};

/// The largest distance from the top left corner of a canvas, and the largest length. The library that
/// GPUI uses for paths ends the process in a debug build when a number that it calculates overflows.
const MAX_DISTANCE: f32 = 1_000_000.0;

/// What a canvas shows. GPUI needs it after the shim gave the tree back, so it is shared.
pub type Drawing = Rc<[Paint]>;

/// The content of a canvas. It fills the element inside its border, and nothing shows outside of it.
///
/// `is_copy` means that the canvas is in the copy of a dragged element, which has no influence on the size
/// that Scala knows.
pub(crate) fn drawing_element<S: EventSink>(sink: S, id: NodeId, is_copy: bool) -> AnyElement {
    canvas(
        move |bounds, _window, cx| {
            // A canvas that is empty or has no finite place shows nothing, so Scala does not need to know
            // its size.
            (is_finite(bounds) && !bounds.is_empty()).then(|| {
                let size = (!is_copy).then_some(bounds.size);
                sink.drawing(id, size, cx)
            })
        },
        |bounds, drawing: Option<Drawing>, window, cx| {
            let mask = ContentMask { bounds };
            window.with_content_mask(Some(mask), |window| {
                for paint in drawing.iter().flat_map(|drawing| drawing.iter()) {
                    show(paint, bounds, window, cx);
                }
            });
        },
    )
    .absolute()
    .top_0()
    .left_0()
    .size_full()
    .into_any_element()
}

/// GPUI adds and multiplies the lengths of a style, so a very large one can give a place that is infinite
/// and a size that is not a number. The library for paths panics for such a place in a debug build.
pub(crate) fn is_finite(bounds: Bounds<Pixels>) -> bool {
    [
        bounds.origin.x,
        bounds.origin.y,
        bounds.size.width,
        bounds.size.height,
    ]
    .into_iter()
    .all(|value| f32::from(value).is_finite())
}

fn show(paint: &Paint, bounds: Bounds<Pixels>, window: &mut Window, cx: &mut App) {
    match paint {
        Paint::Rectangle {
            origin,
            width,
            height,
            radius,
            background,
            border,
        } => {
            let length = |value: &protocol::Pixels| length(*value);
            let size = size(length(width), length(height));
            let transparent = gpui::transparent_black();
            window.paint_quad(quad(
                Bounds {
                    origin: place(origin, bounds.origin),
                    size,
                },
                Corners::all(length(radius)).clamp_radii_for_quad_size(size),
                background.map_or(transparent, |value| color(value).into()),
                border.map_or(px(0.0), |border| length(&border.width)),
                border.map_or(transparent, |border| color(border.color).into()),
                BorderStyle::default(),
            ));
        }
        Paint::Fill { path, color } => {
            show_path(PathBuilder::fill(), path, *color, bounds.origin, window);
        }
        Paint::Stroke { path, width, color } => {
            let builder = PathBuilder::stroke(length(*width));
            show_path(builder, path, *color, bounds.origin, window);
        }
        Paint::Text {
            content,
            position,
            align,
            size,
            color: text_color,
        } => {
            let style = window.text_style();
            let rem_size = window.rem_size();
            let font_size = size.map_or(style.font_size, absolute).to_pixels(rem_size);
            // GPUI draws one line, and does not accept a line break in it.
            let text = content.replace(['\n', '\r'], " ");
            let run = TextRun {
                len: text.len(),
                font: style.font(),
                color: text_color.map_or(style.color, |value| color(value).into()),
                background_color: None,
                underline: None,
                strikethrough: None,
            };
            let runs = if text.is_empty() { vec![] } else { vec![run] };
            let line = (window.text_system()).shape_line(text.into(), font_size, &runs, None);
            let line_height = (style.line_height).to_pixels(font_size.into(), rem_size);
            let before = match align {
                TextAlign::Start => px(0.0),
                TextAlign::Center => line.width() / 2.0,
                TextAlign::End => line.width(),
            };
            let origin = place(position, bounds.origin) - point(before, px(0.0));
            // A font can miss a glyph, and then the other texts must show.
            let _ = line.paint(origin, line_height, GpuiAlign::Left, None, window, cx);
        }
    }
}

fn place(position: &Position, origin: Point<Pixels>) -> Point<Pixels> {
    let within = |value: protocol::Pixels| px(value.value().clamp(-MAX_DISTANCE, MAX_DISTANCE));
    origin + point(within(position.x), within(position.y))
}

/// A negative length counts as 0.
fn length(value: protocol::Pixels) -> Pixels {
    px(value.value().clamp(0.0, MAX_DISTANCE))
}

fn show_path(
    mut builder: PathBuilder,
    steps: &[PathStep],
    path_color: protocol::Color,
    origin: Point<Pixels>,
    window: &mut Window,
) {
    // A path always starts with a place.
    builder.move_to(origin);
    for step in steps {
        match step {
            PathStep::MoveTo(end) => builder.move_to(place(end, origin)),
            PathStep::LineTo(end) => builder.line_to(place(end, origin)),
            PathStep::CurveTo { end, control } => {
                builder.curve_to(place(end, origin), place(control, origin));
            }
            PathStep::CubicTo {
                end,
                first_control,
                second_control,
            } => builder.cubic_bezier_to(
                place(end, origin),
                place(first_control, origin),
                place(second_control, origin),
            ),
            PathStep::ArcTo {
                end,
                radius,
                size,
                direction,
            } => {
                let radius = length(*radius);
                builder.arc_to(
                    point(radius, radius),
                    px(0.0),
                    *size == ArcSize::Large,
                    *direction == ArcDirection::Clockwise,
                    place(end, origin),
                );
            }
            PathStep::Close => builder.close(),
        }
    }
    // GPUI cannot build each path, and then the other ones must show.
    if let Ok(path) = builder.build() {
        window.paint_path(path, color(path_color));
    }
}
