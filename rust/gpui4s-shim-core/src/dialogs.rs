//! The file dialogs of the platform. A dialog does not block, so the app continues to work while it is open.

use std::fs;
use std::path::{Path, PathBuf};
use std::rc::Rc;

use gpui::{App, PathPromptOptions};

use crate::app::Shim;
use crate::protocol::{
    DialogResult, FileKind, FilePlace, FileSize, FilesResult, OpenOptions, PathCount, PathKind,
    PathsResult, PickedFile, RequestId, SaveOptions,
};

/// GPUI on the web answers each dialog with an error. A front end can give a [`FileChooser`].
const HAS_DIALOGS: bool = cfg!(not(target_family = "wasm"));

/// Gets the answer to a [`FileChooser`]. It can run before the chooser returns.
pub type OnFiles = Box<dyn FnOnce(FilesResult)>;

/// Shows the file chooser of a browser, which GPUI does not have. A browser shows it only soon after a click or
/// a key, so the shim calls it in the event of the browser that caused the command.
pub type FileChooser = Rc<dyn Fn(OpenOptions, OnFiles)>;

/// Shows the dialog that opens files or folders.
pub(crate) fn choose_paths(
    shim: &Rc<Shim>,
    request: RequestId,
    kind: PathKind,
    options: OpenOptions,
    cx: &mut App,
) {
    match (kind, shim.file_chooser()) {
        (PathKind::Files, Some(choose)) => {
            let (shim, gpui) = (shim.clone(), cx.to_async());
            let answer = move |result| {
                // The answer can come while the shim still runs the command.
                gpui.spawn(async move |cx| cx.update(|cx| shim.files_chosen(request, result, cx)))
                    .detach();
            };
            choose(options, Box::new(answer));
            return;
        }
        (PathKind::Files, None) if !HAS_DIALOGS => {
            shim.files_chosen(request, FilesResult::Unavailable, cx);
            return;
        }
        (PathKind::Folders, chooser) if !HAS_DIALOGS || chooser.is_some() => {
            shim.paths_chosen(request, PathsResult::Unavailable, cx);
            return;
        }
        (PathKind::Files | PathKind::Folders, _) => {}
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
        cx.update(|cx| match kind {
            PathKind::Files => shim.files_chosen(request, with_files(result), cx),
            PathKind::Folders => shim.paths_chosen(request, result, cx),
        });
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
    if !HAS_DIALOGS || shim.file_chooser().is_some() {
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
        Ok(items) => PathsResult::Chosen { items },
        Err(path) => PathsResult::NotUnicode {
            path: path.to_string_lossy().into_owned(),
        },
    }
}

fn with_files(result: PathsResult) -> FilesResult {
    match result {
        DialogResult::Cancelled => FilesResult::Cancelled,
        DialogResult::Chosen { items } => FilesResult::Chosen {
            items: items.into_iter().map(picked).collect(),
        },
        DialogResult::Unavailable => FilesResult::Unavailable,
        DialogResult::NotUnicode { path } => FilesResult::NotUnicode { path },
        DialogResult::Failed { message } => FilesResult::Failed { message },
        DialogResult::NotAllowed => FilesResult::NotAllowed,
    }
}

/// Asks the disk for the size and the kind. When the disk does not answer, it is a file with the size 0, and the
/// app gets the error when it reads the file.
pub(crate) fn picked(path: String) -> PickedFile {
    let (size, kind) = match fs::metadata(&path) {
        Ok(found) if found.is_dir() => (0, FileKind::Folder),
        Ok(found) => (found.len(), FileKind::File),
        Err(_) => (0, FileKind::File),
    };
    PickedFile {
        place: FilePlace::Path { path },
        size: FileSize::new(size).unwrap_or_default(),
        kind,
    }
}
