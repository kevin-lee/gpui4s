//! The parts of GPUI that only the web front end uses.

use std::borrow::Cow;
use std::cell::Cell;
use std::rc::Rc;
use std::sync::Arc;
use std::time::Duration;

use gpui::{
    App, Application, ApplicationHandle, Bounds, Empty, Platform, QuitMode, WindowHandle, WindowId,
    WindowKind, WindowParams,
};
use gpui_platform_web::{CanvasFontFallback, WebBackendPreference, WebPlatform, WebWindowError};
use gpui4s_shim_core::question::draw_question;

/// GPUI has no font in a browser. It maps its default font to the family "IBM Plex Sans".
/// The license of the font is in `fonts/OFL.txt`.
static FONT: &[u8] = include_bytes!("../fonts/IBMPlexSans-Regular.ttf");

/// The time between 2 questions to GPUI if the graphics failed.
const GRAPHICS_CHECK_INTERVAL: Duration = Duration::from_millis(500);

/// Why the app cannot start.
pub enum StartProblem {
    /// The browser has no graphics that GPUI can use.
    NoGraphics(String),
    FontNotLoaded(String),
}

/// Starts GPUI and returns at once. Later, it calls one of the 2 functions one time. It calls none of
/// them when the browser never answers the request for its graphics.
///
/// The caller must keep the result as long as the app runs.
pub fn start(
    font: Font,
    on_ready: impl FnOnce(&mut App) + 'static,
    on_problem: impl Fn(StartProblem, &mut App) + 'static,
) -> ApplicationHandle {
    // The font has no Chinese, Japanese and Korean, so those characters use the fonts of the browser.
    let platform = Rc::new(WebPlatform::new_with_backend_and_font_fallback(
        false,
        WebBackendPreference::Auto,
        CanvasFontFallback::EmojiAndCjk,
    ));
    let on_problem = Rc::new(on_problem);
    let launched = Rc::new(Cell::new(false));
    let http_client = Arc::new(platform.fetch_http_client());
    let handle = Application::with_platform(platform.clone()).run_embedded({
        let (launched, on_problem) = (launched.clone(), on_problem.clone());
        move |cx| {
            launched.set(true);
            // GPUI cannot quit in a browser, and only prints a warning.
            cx.set_quit_mode(QuitMode::Explicit);
            cx.set_prompt_builder(draw_question);
            // It loads the images with an address.
            cx.set_http_client(http_client);
            match load(font, cx) {
                Ok(()) => on_ready(cx),
                Err(reason) => on_problem(StartProblem::FontNotLoaded(reason), cx),
            }
        }
    });
    handle
        .to_async()
        .spawn(async move |cx| {
            loop {
                cx.background_executor()
                    .timer(GRAPHICS_CHECK_INTERVAL)
                    .await;
                if launched.get() {
                    break;
                }
                if let Some(reason) = graphics_failure(&platform) {
                    cx.update(|cx| on_problem(StartProblem::NoGraphics(reason), cx));
                    break;
                }
            }
        })
        .detach();
    handle
}

/// The bytes of a font file.
#[derive(Clone, Copy)]
pub struct Font(&'static [u8]);

impl Font {
    pub const EMBEDDED: Self = Self(FONT);
    /// The browser test sees with it what a broken font does.
    #[cfg(feature = "test-support")]
    pub const BROKEN: Self = Self(b"not a font");
}

/// GPUI panics at the first draw when it has no font.
fn load(font: Font, cx: &App) -> Result<(), String> {
    let fonts = cx.text_system();
    fonts
        .add_fonts(vec![Cow::Borrowed(font.0)])
        .map_err(|error| format!("{error:#}"))?;
    // In a browser, `add_fonts` gives no error for a file that is not a font.
    if fonts.all_font_names().is_empty() {
        Err("GPUI found no font in the file".to_owned())
    } else {
        Ok(())
    }
}

/// Why the graphics failed. `None` means that GPUI did not finish the start of the graphics.
///
/// When no graphics backend starts, GPUI calls no code of the app. But it refuses a window with a
/// different error than before. Call it only before the launch: GPUI launches the app in the same
/// step in which the graphics become ready, so this function never opens a window.
fn graphics_failure(platform: &WebPlatform) -> Option<String> {
    let params = WindowParams {
        bounds: Bounds::default(),
        titlebar: None,
        kind: WindowKind::Normal,
        is_movable: false,
        app_owns_titlebar_drag: false,
        is_resizable: false,
        is_minimizable: false,
        focus: false,
        show: false,
        icon: None,
        display_id: None,
        window_min_size: None,
        app_id: None,
    };
    let window = WindowHandle::<Empty>::new(WindowId::from(0));
    let error = platform.open_window(window.into(), params).err()?;
    match error.downcast_ref::<WebWindowError>() {
        Some(WebWindowError::GraphicsInitializationPending) => None,
        _ => Some(format!("{error:#}")),
    }
}
