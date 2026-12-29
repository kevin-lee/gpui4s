//! The question that GPUI draws in the window when the platform has no dialog, as in a browser.

use gpui::{
    App, IndentAdjustment, LineFragment, PromptButton, PromptHandle, PromptLevel,
    RenderablePromptHandle, Window, fallback_prompt_renderer,
};

/// The width of a text in the prompt of GPUI, in rems: `w_72` without the padding `p_3` on 2 sides.
const TEXT_WIDTH: f32 = 18.0 - 2.0 * 0.75;

/// The sizes of the texts in the prompt of GPUI, in rems.
const MESSAGE_SIZE: f32 = 1.0;
const DETAIL_SIZE: f32 = 0.875;

/// Draws the prompt of GPUI. A front end gives it to `App::set_prompt_builder` when its platform has
/// no dialog.
///
/// GPUI does not break a long line in its prompt and cuts it off, so this function breaks it.
pub fn draw_question(
    level: PromptLevel,
    message: &str,
    detail: Option<&str>,
    answers: &[PromptButton],
    handle: PromptHandle,
    window: &mut Window,
    cx: &mut App,
) -> RenderablePromptHandle {
    let message = break_lines(message, MESSAGE_SIZE, window, cx);
    let detail = detail.map(|detail| break_lines(detail, DETAIL_SIZE, window, cx));
    fallback_prompt_renderer(
        level,
        &message,
        detail.as_deref(),
        answers,
        handle,
        window,
        cx,
    )
}

/// Puts a line break in the place of the space where a line is full. `size` is in rems.
fn break_lines(text: &str, size: f32, window: &Window, cx: &App) -> String {
    let rem = window.rem_size();
    let font = window.text_style().font();
    let mut wrapper = cx.text_system().line_wrapper(font, rem * size);
    let lines = text.lines().map(|line| {
        let fragments = [LineFragment::text(line)];
        let ends = wrapper
            .wrap_line(&fragments, rem * TEXT_WIDTH, IndentAdjustment::default())
            .map(|boundary| boundary.ix)
            .chain([line.len()]);
        let mut start = 0;
        let parts = ends.map(|end| line[std::mem::replace(&mut start, end)..end].trim());
        parts.collect::<Vec<_>>().join("\n")
    });
    lines.collect::<Vec<_>>().join("\n")
}

#[cfg(test)]
mod tests {
    use gpui::{Empty, TestAppContext, px};

    use super::*;

    #[gpui::test]
    fn a_long_text_has_several_lines_that_fit_and_loses_no_word(cx: &mut TestAppContext) {
        let text = "If you quit now, you can lose the work that is not done. \
                    If you wait, the app closes when the work is done.";
        let (_view, cx) = cx.add_window_view(|_window, _cx| Empty);

        cx.update(|window, cx| {
            let broken = break_lines(text, DETAIL_SIZE, window, cx);

            assert!(broken.lines().count() > 1, "{broken}");
            assert_eq!(broken.replace('\n', " "), text);
            for line in broken.lines() {
                let size = window.rem_size() * DETAIL_SIZE;
                let run = window.text_style().to_run(line.len());
                let shaped =
                    window
                        .text_system()
                        .shape_line(line.to_owned().into(), size, &[run], None);
                assert!(shaped.width() <= px(264.0), "{line}: {:?}", shaped.width());
            }
        });
    }

    #[gpui::test]
    fn a_short_text_and_own_line_breaks_stay_the_same(cx: &mut TestAppContext) {
        let (_view, cx) = cx.add_window_view(|_window, _cx| Empty);

        cx.update(|window, cx| {
            for text in ["", "Saving", "one\ntwo", "한글"] {
                assert_eq!(break_lines(text, MESSAGE_SIZE, window, cx), text);
            }
        });
    }
}
