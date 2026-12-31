//! Where a new window opens.

use gpui::{Bounds, Pixels, Point, Size, px};

/// How far a new window is to the right of the window before it, and below it. GPUI uses the same distance.
const STEP: f32 = 25.0;

/// The place of a new window: a little below and to the right of `base`, so a person sees both. `steps` is 2 for the
/// second window that opens at the same time, and so on. Where the screen ends, the window starts again at the
/// other side of the screen.
pub(crate) fn beside(
    base: Point<Pixels>,
    steps: usize,
    size: Size<Pixels>,
    screen: Bounds<Pixels>,
) -> Bounds<Pixels> {
    let size = size.min(&screen.size);
    let offset = px(STEP * steps as f32);
    let along = |base: Pixels, length: Pixels, start: Pixels, end: Pixels| {
        let last = end - length;
        if base >= start && base + offset <= last {
            base + offset
        } else {
            (start + offset).min(last)
        }
    };
    let origin = Point {
        x: along(base.x, size.width, screen.left(), screen.right()),
        y: along(base.y, size.height, screen.top(), screen.bottom()),
    };
    Bounds { origin, size }
}

#[cfg(test)]
mod tests {
    use super::*;
    use gpui::{point, size};

    fn screen() -> Bounds<Pixels> {
        Bounds {
            origin: point(px(100.0), px(30.0)),
            size: size(px(1000.0), px(800.0)),
        }
    }

    fn place(base: (f32, f32), steps: usize, width: f32, height: f32) -> (f32, f32, f32, f32) {
        let at = beside(
            point(px(base.0), px(base.1)),
            steps,
            size(px(width), px(height)),
            screen(),
        );
        (
            at.origin.x.into(),
            at.origin.y.into(),
            at.size.width.into(),
            at.size.height.into(),
        )
    }

    #[test]
    fn a_window_is_a_step_below_and_to_the_right() {
        assert_eq!(
            place((200.0, 100.0), 1, 300.0, 200.0),
            (225.0, 125.0, 300.0, 200.0)
        );
        assert_eq!(
            place((200.0, 100.0), 3, 300.0, 200.0),
            (275.0, 175.0, 300.0, 200.0)
        );
    }

    #[test]
    fn a_window_that_does_not_fit_starts_at_the_other_side() {
        assert_eq!(
            place((790.0, 100.0), 1, 300.0, 200.0),
            (125.0, 125.0, 300.0, 200.0)
        );
        assert_eq!(
            place((200.0, 620.0), 1, 300.0, 200.0),
            (225.0, 55.0, 300.0, 200.0)
        );
        // The first window is partly outside.
        assert_eq!(
            place((-50.0, 100.0), 1, 300.0, 200.0),
            (125.0, 125.0, 300.0, 200.0)
        );
    }

    #[test]
    fn a_window_is_never_larger_than_the_screen() {
        assert_eq!(
            place((200.0, 100.0), 1, 5000.0, 5000.0),
            (100.0, 30.0, 1000.0, 800.0)
        );
        assert_eq!(
            place((200.0, 100.0), 9, 990.0, 200.0),
            (110.0, 325.0, 990.0, 200.0)
        );
    }
}
