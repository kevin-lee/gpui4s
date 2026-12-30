//! A virtual list: a container that scrolls, with elements only for the rows near its view.
//!
//! All rows have the same height, and Scala gives it. So the place of each row is known, and the
//! element has the height of all rows without making them.
//!
//! GPUI knows the view only while it draws. So the element asks for its rows there, and the shim then
//! asks Scala when the tree does not have them ([`needed_rows`]). GPUI's `uniform_list` also calls a
//! function there. The shim does not use it, because it measures the first row in each frame, has no
//! rows outside the view for the Tab key, and does not draw a row with the focus that is outside the
//! view, so that row would get no keys.

use std::ops::Range;

use gpui::{
    AnyElement, App, AvailableSpace, Bounds, Element, ElementId, GlobalElementId,
    InspectorElementId, IntoElement, LayoutId, ParentElement, Pixels, Style, Styled, Window, div,
    point, px, relative, size,
};

use crate::element::EventSink;
use crate::protocol::{AbsoluteLength, NodeId, RowCount};
use crate::tree::ListNode;

/// The number of rows that Scala makes above the view, and also below it. So a small scroll needs no
/// call of Scala, and the Tab key finds the next row.
pub(crate) const EXTRA_ROWS: usize = 10;

/// A smaller height counts as this one. Without a limit, a height of 0 would put all rows into the
/// view.
const MIN_ROW_HEIGHT: Pixels = px(1.0);

/// The rows from `extra` rows above the view to `extra` rows below it.
fn around(visible: &Range<usize>, extra: usize, count: usize) -> Range<usize> {
    if visible.is_empty() {
        visible.clone()
    } else {
        visible.start.saturating_sub(extra)..(visible.end + extra).min(count)
    }
}

/// If a row that the tree has is drawn. A row with the focus also is drawn outside the view, because it
/// must get the keys.
pub(crate) fn is_drawn(index: usize, visible: &Range<usize>, count: usize) -> bool {
    around(visible, EXTRA_ROWS, count).contains(&index)
}

/// The rows that Scala must give now. `None` means that the tree has all rows of the view, and not too
/// many other ones.
///
/// `keep` has the children that must stay, and `kept` the ones that Scala knows from the last request.
/// Scala must know a new one before the app changes its list, so it is a reason to ask.
pub(crate) fn needed_rows(
    list: &ListNode,
    visible: &Range<usize>,
    keep: &[NodeId],
    kept: &[NodeId],
) -> Option<Range<usize>> {
    let count = list.rows.count.value() as usize;
    let held: Vec<usize> = (list.rows.indexes.iter())
        .map(|index| index.value() as usize)
        .collect();
    let has_view = (visible.clone()).all(|index| held.binary_search(&index).is_ok());
    // A row stays for a while after it left the extra rows, so a small scroll does not ask each time.
    let near = around(visible, 2 * EXTRA_ROWS, count);
    let has_old = (held.iter().zip(&list.children))
        .any(|(index, child)| !near.contains(index) && !keep.contains(child));
    (!has_view || has_old || keep != kept).then(|| around(visible, EXTRA_ROWS, count))
}

/// The rows that show between 2 places of the list.
fn visible_rows(top: Pixels, bottom: Pixels, height: Pixels, count: usize) -> Range<usize> {
    let at = |place: Pixels| place.to_f64() / height.to_f64();
    let first = (at(top).floor().max(0.0) as usize).min(count);
    let last = (at(bottom).ceil().max(0.0) as usize).min(count);
    first..last.max(first)
}

/// All rows of a list as one element.
pub(crate) struct RowsElement<S> {
    pub sink: S,
    pub list: NodeId,
    pub count: RowCount,
    pub height: AbsoluteLength,
    /// The level of the rows in the tree.
    pub level: usize,
}

impl<S> RowsElement<S> {
    fn row_height(&self, window: &Window) -> Pixels {
        crate::element::absolute(self.height)
            .to_pixels(window.rem_size())
            .max(MIN_ROW_HEIGHT)
    }
}

impl<S: EventSink> Element for RowsElement<S> {
    type RequestLayoutState = ();
    type PrepaintState = Vec<AnyElement>;

    fn id(&self) -> Option<ElementId> {
        None
    }

    fn source_location(&self) -> Option<&'static std::panic::Location<'static>> {
        None
    }

    fn request_layout(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        window: &mut Window,
        cx: &mut App,
    ) -> (LayoutId, ()) {
        let mut style = Style {
            flex_shrink: 0.0,
            ..Style::default()
        };
        style.size.width = relative(1.0).into();
        style.size.height = (self.row_height(window) * self.count.value() as f32).into();
        (window.request_layout(style, None, cx), ())
    }

    fn prepaint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        bounds: Bounds<Pixels>,
        _layout: &mut (),
        window: &mut Window,
        cx: &mut App,
    ) -> Vec<AnyElement> {
        let height = self.row_height(window);
        let view = window.content_mask().bounds.intersect(&bounds);
        let visible = visible_rows(
            view.top() - bounds.top(),
            view.bottom() - bounds.top(),
            height,
            self.count.value() as usize,
        );
        let rows = self.sink.rows(self.list, &visible, self.level, window, cx);
        let space = size(
            AvailableSpace::Definite(bounds.size.width),
            AvailableSpace::Definite(height),
        );
        rows.into_iter()
            .map(|(index, row)| {
                let mut row = div()
                    .w_full()
                    .h(height)
                    .overflow_hidden()
                    .child(row)
                    .into_any_element();
                row.layout_as_root(space, window, cx);
                let place = bounds.origin + point(px(0.0), height * index as f32);
                row.prepaint_at(place, window, cx);
                row
            })
            .collect()
    }

    fn paint(
        &mut self,
        _id: Option<&GlobalElementId>,
        _inspector_id: Option<&InspectorElementId>,
        _bounds: Bounds<Pixels>,
        _layout: &mut (),
        rows: &mut Vec<AnyElement>,
        window: &mut Window,
        cx: &mut App,
    ) {
        for row in rows {
            row.paint(window, cx);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::protocol::RowIndex;
    use crate::tree::Rows;

    /// The child of the row 3 is the node 103.
    fn list(count: u32, held: impl IntoIterator<Item = u32>) -> ListNode {
        let indexes: Vec<RowIndex> = (held.into_iter())
            .map(|index| RowIndex::new(index).expect("a valid index"))
            .collect();
        ListNode {
            children: (indexes.iter())
                .map(|index| NodeId(u64::from(index.value()) + 100))
                .collect(),
            rows: Rows {
                count: RowCount::new(count).expect("a valid count"),
                indexes,
                ..Rows::default()
            },
            ..ListNode::default()
        }
    }

    #[test]
    fn the_view_shows_each_row_that_has_a_part_in_it() {
        let rows = |top: f32, bottom: f32| visible_rows(px(top), px(bottom), px(20.0), 100);
        assert_eq!(rows(0.0, 100.0), 0..5);
        assert_eq!(rows(1.0, 101.0), 0..6);
        assert_eq!(rows(20.0, 120.0), 1..6);
        assert_eq!(rows(1950.0, 2050.0), 97..100);
        // The list is outside the view.
        assert_eq!(rows(0.0, 0.0), 0..0);
        assert_eq!(rows(3000.0, 3100.0), 100..100);
    }

    #[test]
    fn scala_makes_a_few_rows_around_the_view() {
        let ask = |visible: Range<usize>| needed_rows(&list(100, []), &visible, &[], &[]);
        assert_eq!(ask(0..5), Some(0..15));
        assert_eq!(ask(50..55), Some(40..65));
        assert_eq!(ask(97..100), Some(87..100));
        assert_eq!(ask(0..0), None);
    }

    #[test]
    fn a_small_scroll_asks_only_when_the_extra_rows_are_used() {
        let list = list(100, 40..65);
        let ask = |visible: Range<usize>| needed_rows(&list, &visible, &[], &[]);
        for visible in [50..55, 40..45, 60..65, 45..50] {
            assert_eq!(ask(visible.clone()), None, "{visible:?}");
        }
        assert_eq!(ask(61..66), Some(51..76));
        assert_eq!(ask(39..44), Some(29..54));
    }

    #[test]
    fn old_rows_go_when_they_are_far_away_and_a_kept_one_stays() {
        // The row 3 stayed after a scroll.
        let list = list(1000, [3].into_iter().chain(490..515));
        let kept = NodeId(103);
        let ask = |keep: &[NodeId], known: &[NodeId]| needed_rows(&list, &(500..505), keep, known);
        assert_eq!(ask(&[kept], &[kept]), None);
        assert_eq!(ask(&[], &[]), Some(490..515));
        // Scala must know which rows stay, before the app changes the list.
        assert_eq!(ask(&[kept], &[]), Some(490..515));
        assert_eq!(ask(&[], &[kept]), Some(490..515));
    }

    #[test]
    fn a_list_outside_the_view_keeps_no_rows() {
        assert_eq!(
            needed_rows(&list(100, 0..15), &(0..0), &[], &[]),
            Some(0..0)
        );
    }
}
