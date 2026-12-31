//! The file chooser of the browser, and the files that a person drops on the page. GPUI has neither in a browser.

use std::cell::RefCell;
use std::rc::Rc;

use gpui4s_shim_core::app::{FilesDrag, Shim};
use gpui4s_shim_core::dialogs::OnFiles;
use gpui4s_shim_core::protocol::{
    FileId, FileKind, FilePlace, FileSize, FilesResult, PathCount, PickedFile,
};
use js_sys::{Array, Function};
use wasm_bindgen::prelude::*;

#[wasm_bindgen(module = "/js/files.js")]
extern "C" {
    #[wasm_bindgen(js_name = chooseFiles)]
    fn choose_files(many: bool, on_done: &JsValue);

    #[wasm_bindgen(js_name = listenToFileDrags)]
    fn listen_to_file_drags(on_drag: &JsValue) -> Function;

    /// The `File` object for an ID, or `undefined`.
    #[wasm_bindgen(js_name = fileOf)]
    pub fn file_of(id: f64) -> JsValue;
}

thread_local! {
    /// Ends the listeners for dropped files.
    static STOP: RefCell<Option<Function>> = const { RefCell::new(None) };
}

/// Lets the shim use the files of the browser. Call it one time, before the launch of the app.
pub fn connect(shim: &Rc<Shim>) {
    shim.use_file_chooser(Rc::new(|options, on_files: OnFiles| {
        let on_done =
            Closure::once_into_js(move |files: JsValue, name: JsValue, message: JsValue| {
                on_files(result_of(&files, name.as_string(), message.as_string()));
            });
        choose_files(options.count == PathCount::Many, &on_done);
    }));
    let shim = shim.clone();
    let on_drag = Closure::<dyn FnMut(String, f64, f64, Array)>::new(
        move |event: String, x: f64, y: f64, files: Array| {
            let step = match event.as_str() {
                "dragenter" => FilesDrag::Enter,
                "dragleave" => FilesDrag::Leave,
                "drop" => FilesDrag::Drop {
                    files: files.iter().filter_map(|file| picked(&file)).collect(),
                },
                _ => FilesDrag::Move,
            };
            shim.drag_files_in(step, x as f32, y as f32);
        },
    );
    STOP.set(Some(listen_to_file_drags(&on_drag.into_js_value())));
}

/// Ends the listeners, because the app ended.
pub fn disconnect() {
    if let Some(stop) = STOP.take() {
        let _ = stop.call0(&JsValue::NULL);
    }
}

fn result_of(files: &JsValue, name: Option<String>, message: Option<String>) -> FilesResult {
    match (files.dyn_ref::<Array>(), name) {
        (Some(files), _) => FilesResult::Chosen {
            items: files.iter().filter_map(|file| picked(&file)).collect(),
        },
        (None, None) => FilesResult::Cancelled,
        (None, Some(name)) if name == "NotAllowedError" => FilesResult::NotAllowed,
        (None, Some(name)) => FilesResult::Failed {
            message: format!("{name}: {}", message.unwrap_or_default()),
        },
    }
}

/// Reads what `keep` in `files.js` makes.
fn picked(file: &JsValue) -> Option<PickedFile> {
    let file = file.dyn_ref::<Array>()?;
    let is_folder = file.get(3).as_bool()?;
    Some(PickedFile {
        place: FilePlace::Browser {
            id: FileId(file.get(0).as_f64()? as u64),
            name: file.get(1).as_string()?,
        },
        size: FileSize::new(file.get(2).as_f64()? as u64)?,
        kind: if is_folder {
            FileKind::Folder
        } else {
            FileKind::File
        },
    })
}
