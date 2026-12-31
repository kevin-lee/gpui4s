//! The file dialogs in a test window. The test platform keeps each dialog until the test answers it.

use std::ffi::OsString;
use std::os::unix::ffi::OsStringExt;
use std::path::PathBuf;

use super::*;
use crate::dialogs::OnFiles;
use crate::protocol::{
    FileId, FileKind, FilePlace, FileSize, FilesResult, OpenOptions, PathCount, PathKind,
    PathsResult, PickedFile, SaveOptions,
};

fn choose(request: u64, kind: PathKind, count: PathCount, label: Option<&str>) -> Command {
    Command::ChoosePaths {
        request: RequestId(request),
        kind,
        options: OpenOptions {
            count,
            button_label: label.map(str::to_owned),
        },
    }
}

fn choose_save(request: u64, folder: Option<&str>) -> Command {
    Command::ChooseSavePath {
        request: RequestId(request),
        options: SaveOptions {
            folder: folder.map(str::to_owned),
            name: Some("한글 파일.txt".to_owned()),
        },
    }
}

fn answer(request: u64, result: PathsResult) -> Event {
    Event::PathsChosen {
        request: RequestId(request),
        result,
    }
}

fn chosen(paths: &[&str]) -> PathsResult {
    PathsResult::Chosen {
        items: paths.iter().map(|&path| path.to_owned()).collect(),
    }
}

fn files_answer(request: u64, result: FilesResult) -> Event {
    Event::FilesChosen {
        request: RequestId(request),
        result,
    }
}

fn file(path: &str, size: u64, kind: FileKind) -> PickedFile {
    PickedFile {
        place: FilePlace::Path {
            path: path.to_owned(),
        },
        size: FileSize::new(size).unwrap(),
        kind,
    }
}

/// Files that do not exist, so they have the size 0.
fn chosen_files(paths: &[&str]) -> FilesResult {
    let items = paths.iter().map(|path| file(path, 0, FileKind::File));
    FilesResult::Chosen {
        items: items.collect(),
    }
}

/// The app of `button_app` after the commands.
fn app_with(commands: &[Command]) -> (Scala, TestApp) {
    let scala = Scala::new(&button_app(), no_reaction);
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    send(&scala, &app, commands);
    (scala, app)
}

#[test]
fn a_dialog_gives_the_paths_with_korean_text_and_spaces() {
    let (scala, app) = app_with(&[choose(1, PathKind::Files, PathCount::Many, Some("Import"))]);
    assert_eq!(scala.events(), []);

    let paths = ["/tmp/한글 파일.txt", "/tmp/ᄒ\u{1161}\u{11ab}.txt"];
    let options = app
        .choose_paths(Some(paths.map(PathBuf::from).to_vec()))
        .expect("a dialog is open");

    assert!(options.files && !options.directories && options.multiple);
    assert_eq!(options.prompt.as_deref(), Some("Import"));
    assert_eq!(scala.events(), [files_answer(1, chosen_files(&paths))]);
    app.end();
}

#[test]
fn a_dialog_for_one_folder_has_these_options() {
    let (scala, app) = app_with(&[choose(2, PathKind::Folders, PathCount::One, None)]);

    let options = app
        .choose_paths(Some(vec!["/tmp".into()]))
        .expect("a dialog is open");

    assert!(!options.files && options.directories && !options.multiple);
    assert_eq!(options.prompt, None);
    assert_eq!(scala.events(), [answer(2, chosen(&["/tmp"]))]);
    app.end();
}

#[test]
fn a_cancelled_dialog_and_one_with_no_path_are_cancelled() {
    let one = |request| choose(request, PathKind::Files, PathCount::One, None);
    let (scala, app) = app_with(&[one(1), one(2), choose_save(3, None)]);

    assert!(app.choose_paths(None).is_some());
    assert!(app.choose_paths(Some(Vec::new())).is_some());
    assert!(app.choose_new_path(None).is_some());

    let cancelled = [
        files_answer(1, FilesResult::Cancelled),
        files_answer(2, FilesResult::Cancelled),
        answer(3, PathsResult::Cancelled),
    ];
    assert_eq!(scala.events(), cancelled);
    app.end();
}

#[test]
fn a_save_dialog_starts_in_the_folder_and_gives_the_path() {
    let (scala, app) = app_with(&[choose_save(1, Some("/tmp/새 폴더")), choose_save(2, None)]);
    assert!(app.has_save_dialog() && !app.has_open_dialog());

    let path = "/tmp/새 폴더/다른 이름.txt";
    assert_eq!(
        app.choose_new_path(Some(path.into())),
        Some("/tmp/새 폴더".into())
    );
    // macOS selects the folder when the app gives none.
    assert_eq!(app.choose_new_path(Some("/b".into())), Some(PathBuf::new()));

    let expected = [answer(1, chosen(&[path])), answer(2, chosen(&["/b"]))];
    assert_eq!(scala.events(), expected);
    app.end();
}

#[test]
fn a_path_that_is_not_unicode_is_an_error_with_a_replacement_character() {
    let (scala, app) = app_with(&[
        choose(1, PathKind::Files, PathCount::Many, None),
        choose_save(2, None),
    ]);
    let wrong = PathBuf::from(OsString::from_vec(b"/tmp/\xff.txt".to_vec()));

    app.choose_paths(Some(vec!["/tmp/a".into(), wrong.clone()]));
    app.choose_new_path(Some(wrong));

    let path = "/tmp/\u{fffd}.txt".to_owned();
    let expected = [
        files_answer(1, FilesResult::NotUnicode { path: path.clone() }),
        answer(2, PathsResult::NotUnicode { path }),
    ];
    assert_eq!(scala.events(), expected);
    app.end();
}

#[test]
fn an_error_of_the_platform_and_a_dialog_that_goes_away_are_failures() {
    let failed = |message: &str| PathsResult::Failed {
        message: message.to_owned(),
    };
    let of_platform: Result<_, ()> = Ok(Err("no dialog"));
    assert_eq!(crate::dialogs::result_of(of_platform), failed("no dialog"));
    let gone: Result<Result<_, String>, _> = Err(());
    let expected = failed("The dialog went away with no answer");
    assert_eq!(crate::dialogs::result_of(gone), expected);
}

#[test]
fn the_app_works_while_a_dialog_is_open() {
    let (scala, mut app) = app_with(&[choose(1, PathKind::Files, PathCount::One, None)]);
    let button = scala
        .shim
        .state
        .borrow()
        .tree
        .window(WindowId(1))
        .unwrap()
        .root;

    assert!(app.click(button_of(&scala, button), Modifiers::none()));
    assert_eq!(scala.clicks().len(), 1);
    assert!(app.has_open_dialog());

    app.choose_paths(None);
    let last = scala.events().pop();
    assert_eq!(last, Some(files_answer(1, FilesResult::Cancelled)));
    app.end();
}

/// The node that listens to clicks.
fn button_of(scala: &Scala, root: NodeId) -> NodeId {
    let tree = &scala.shim.state.borrow().tree;
    (0..100)
        .map(NodeId)
        .find(|&id| tree.listens(id, EventKind::Click))
        .unwrap_or(root)
}

#[test]
fn a_dialog_from_inside_a_click_opens_and_an_answer_after_the_end_changes_nothing() {
    let scala = Scala::new(&button_app(), |event| match event {
        Event::Click { .. } => vec![choose_save(1, None)],
        _ => Vec::new(),
    });
    let mut app = TestApp::launch(&scala.shim);
    app.click(button_of(&scala, NodeId(0)), Modifiers::none());
    assert!(app.has_save_dialog());

    assert!(app.close_window());
    app.choose_new_path(None);
    app.end();
}

#[test]
fn a_file_has_its_size_and_a_folder_is_a_folder() {
    let folder = std::env::temp_dir().join(format!("gpui4s 한글 {}", std::process::id()));
    let text = folder.join("한글 파일.txt");
    std::fs::create_dir_all(&folder).unwrap();
    std::fs::write(&text, "하나\n").unwrap();
    let (scala, app) = app_with(&[choose(1, PathKind::Files, PathCount::Many, None)]);
    app.choose_paths(Some(vec![text.clone(), folder.clone()]));

    let items = vec![
        file(text.to_str().unwrap(), 7, FileKind::File),
        file(folder.to_str().unwrap(), 0, FileKind::Folder),
    ];
    assert_eq!(
        scala.events(),
        [files_answer(1, FilesResult::Chosen { items })]
    );
    app.end();
    std::fs::remove_file(text).unwrap();
    std::fs::remove_dir(folder).unwrap();
}

/// A file chooser as in a browser. The test answers it with the functions in the list.
type OpenChoosers = Rc<RefCell<Vec<(OpenOptions, OnFiles)>>>;

fn app_with_chooser() -> (Scala, TestApp, OpenChoosers) {
    let scala = Scala::new(&button_app(), no_reaction);
    let open: OpenChoosers = Rc::default();
    scala.shim.use_file_chooser(Rc::new({
        let open = open.clone();
        move |options, answer| open.borrow_mut().push((options, answer))
    }));
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    (scala, app, open)
}

#[test]
fn a_file_chooser_takes_the_place_of_the_dialog_for_files() {
    let (scala, mut app, open) = app_with_chooser();
    send(
        &scala,
        &app,
        &[choose(1, PathKind::Files, PathCount::Many, None)],
    );
    assert!(!app.has_open_dialog());
    let (options, answer) = open.borrow_mut().pop().expect("the chooser is open");
    assert_eq!(options.count, PathCount::Many);

    // The app works while the chooser is open.
    assert!(app.click(button_of(&scala, NodeId(0)), Modifiers::none()));
    assert_eq!(scala.clicks().len(), 1);
    scala.forget();

    let items = vec![PickedFile {
        place: FilePlace::Browser {
            id: FileId(1),
            name: "한글 파일.txt".to_owned(),
        },
        size: FileSize::new(3).unwrap(),
        kind: FileKind::File,
    }];
    let result = FilesResult::Chosen { items };
    answer(result.clone());
    app.run_until_parked();
    assert_eq!(scala.events(), [files_answer(1, result)]);
    app.end();
}

#[test]
fn a_file_chooser_can_answer_before_it_returns() {
    let scala = Scala::new(&button_app(), no_reaction);
    (scala.shim).use_file_chooser(Rc::new(|_options, answer| answer(FilesResult::NotAllowed)));
    let app = TestApp::launch(&scala.shim);
    scala.forget();
    send(
        &scala,
        &app,
        &[choose(1, PathKind::Files, PathCount::One, None)],
    );
    assert_eq!(scala.events(), [files_answer(1, FilesResult::NotAllowed)]);
    app.end();
}

#[test]
fn with_a_file_chooser_the_other_dialogs_are_unavailable() {
    let (scala, app, open) = app_with_chooser();
    let folders = choose(1, PathKind::Folders, PathCount::One, None);
    send(&scala, &app, &[folders, choose_save(2, None)]);
    assert!(!app.has_open_dialog() && !app.has_save_dialog() && open.borrow().is_empty());
    let expected = [1, 2].map(|request| answer(request, PathsResult::Unavailable));
    assert_eq!(scala.events(), expected);
    app.end();
}
