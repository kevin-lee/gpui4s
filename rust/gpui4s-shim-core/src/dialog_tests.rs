//! The file dialogs in a test window. The test platform keeps each dialog until the test answers it.

use std::ffi::OsString;
use std::os::unix::ffi::OsStringExt;
use std::path::PathBuf;

use super::*;
use crate::protocol::{OpenOptions, PathCount, PathKind, PathsResult, SaveOptions};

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
        paths: paths.iter().map(|&path| path.to_owned()).collect(),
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
    assert_eq!(scala.events(), [answer(1, chosen(&paths))]);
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

    let cancelled = [1, 2, 3].map(|request| answer(request, PathsResult::Cancelled));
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

    let error = PathsResult::NotUnicode {
        path: "/tmp/\u{fffd}.txt".to_owned(),
    };
    assert_eq!(scala.events(), [answer(1, error.clone()), answer(2, error)]);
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
    assert_eq!(last, Some(answer(1, PathsResult::Cancelled)));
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
