//! The file dialogs of the platform. A dialog does not block, so the app continues to work while it is open.

use std::path::{Path, PathBuf};
use std::rc::Rc;

use gpui::{App, PathPromptOptions};

use crate::app::Shim;
use crate::protocol::{OpenOptions, PathCount, PathKind, PathsResult, RequestId, SaveOptions};

/// GPUI on the web answers each dialog with an error.
const HAS_DIALOGS: bool = cfg!(not(target_family = "wasm"));

/// Shows the dialog that opens files or folders.
pub(crate) fn choose_paths(
    shim: &Rc<Shim>,
    request: RequestId,
    kind: PathKind,
    options: OpenOptions,
    cx: &mut App,
) {
    if !HAS_DIALOGS {
        shim.paths_chosen(request, PathsResult::Unavailable, cx);
        return;
    }
    let answer = cx.prompt_for_paths(PathPromptOptions {
        files: kind == PathKind::Files,
        directories: kind == PathKind::Folders,
        multiple: options.count == PathCount::Many,
        prompt: options.button_label.map(Into::into),
    });
    let shim = shim.clone();
    cx.spawn(async move |cx| {
        let result = result_of(answer.await);
        cx.update(|cx| shim.paths_chosen(request, result, cx));
    })
    .detach();
}

/// Shows the dialog for the place of a new file.
pub(crate) fn choose_save_path(
    shim: &Rc<Shim>,
    request: RequestId,
    options: SaveOptions,
    cx: &mut App,
) {
    if !HAS_DIALOGS {
        shim.paths_chosen(request, PathsResult::Unavailable, cx);
        return;
    }
    // GPUI wants a folder. An empty path is no folder for macOS, and then the dialog selects one.
    let folder = options.folder.unwrap_or_default();
    let answer = cx.prompt_for_new_path(Path::new(&folder), options.name.as_deref());
    let shim = shim.clone();
    cx.spawn(async move |cx| {
        let answer = answer.await;
        let result = result_of(answer.map(|answer| answer.map(|path| path.map(|path| vec![path]))));
        cx.update(|cx| shim.paths_chosen(request, result, cx));
    })
    .detach();
}

/// The outer error means that the dialog went away with no answer.
pub(crate) fn result_of<E, C>(answer: Result<Result<Option<Vec<PathBuf>>, E>, C>) -> PathsResult
where
    E: std::fmt::Display,
{
    match answer {
        Ok(Ok(Some(paths))) if !paths.is_empty() => chosen(paths),
        Ok(Ok(_)) => PathsResult::Cancelled,
        Ok(Err(error)) => PathsResult::Failed {
            message: format!("{error:#}"),
        },
        Err(_) => PathsResult::Failed {
            message: "The dialog went away with no answer".to_owned(),
        },
    }
}

/// A `String` of Scala cannot have a path that is not Unicode. With a replacement character, it would be
/// the path of a different file.
fn chosen(paths: Vec<PathBuf>) -> PathsResult {
    let paths: Result<Vec<String>, PathBuf> = (paths.into_iter())
        .map(|path| path.into_os_string().into_string().map_err(PathBuf::from))
        .collect();
    match paths {
        Ok(paths) => PathsResult::Chosen { paths },
        Err(path) => PathsResult::NotUnicode {
            path: path.to_string_lossy().into_owned(),
        },
    }
}
