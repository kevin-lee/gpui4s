//! Runs an app: it keeps the retained tree, shows it in GPUI windows, and sends events to Scala.
//!
//! Rules of the design (sections 3.3 and 4.3) that this file follows:
//!
//! - [`Shim::apply`] changes only the state of the shim. It needs no GPUI context, so Scala can
//!   call it from inside an event callback, where GPUI lends its context to the shim.
//! - After each event, the shim draws the changed windows again and does the window tasks, because
//!   it has the GPUI context there.
//! - The shim holds no borrow of its state while it calls Scala.
//!
//! Mouse moves and scroll events can come many times in one frame. GPUI calls a Rust listener for each
//! one, and draws one time. The shim does the same for Scala: it keeps these events, and sends all of
//! them as one batch directly before GPUI draws. Scala runs `update` for each, and `view` one time.
//! Each other event sends the waiting ones first, so the order stays the same.
//!
//! The Tab key moves the focus to the next node that is a tab stop, and Shift+Tab to the one before it,
//! with no call to Scala. GPUI has the functions for it and binds no key to them. A node that gets the
//! focus from the keyboard or from Scala scrolls into view, which GPUI does not do.
//!
//! A menu takes the focus when it opens. When a popup or a menu goes away with the focus in it, the node that
//! had the focus before gets it back.
//!
//! The question before a close: Scala sets it while work runs that must not be lost. So the shim can
//! answer the close button at once, with no call to Scala. The question is a dialog of the platform
//! that does not block, so the app continues behind it. GPUI cannot close the dialog from code, so it
//! stays open until a person answers, also when the work ends before that.
//!
//! An app can have more windows. The main one is the app: its close button ends the app, and the question before
//! a close is always in it. The close button of an extra window only asks Scala. The focus, the popups and the
//! waiting events belong to one window. A menu item is for the window that was active last.

use std::cell::{OnceCell, RefCell};
use std::collections::{BTreeSet, HashMap, HashSet};
use std::ops::Range;
use std::rc::Rc;
use std::sync::Arc;
use std::time::Duration;

use gpui::{
    AnyElement, AnyWindowHandle, App, AsyncApp, Bounds, ClipboardItem, ClipboardReadError, Context,
    DisplayId, EntityId, ExternalPaths, FileDropEvent, IntoElement, Keystroke, KeystrokeEvent,
    Modifiers, PlatformInput, Point, PromptButton, PromptLevel, Render, Size, TitlebarOptions,
    Window, WindowBounds, WindowHandle, WindowOptions, div, point, prelude::*, px, size,
};

use crate::OnAppEnd;
use crate::actions::called_action;
use crate::dialogs::{self, FileChooser};
use crate::drag::{self, Drag, Dragged};
use crate::drawing::Drawing;
use crate::element::{
    EventSink, InputLayer, ListView, MAX_DRAWN_LEVELS, build_dragged_copy, build_root, build_rows,
    build_tooltip, modifiers, pixels, position,
};
use crate::handles::Handles;
use crate::images;
use crate::layers::MAX_LAYERS;
use crate::list::needed_rows;
use crate::menus;
use crate::placement::beside;
#[cfg(any(test, feature = "drawn-texts"))]
use std::collections::BTreeMap;

#[cfg(any(test, feature = "drawn-texts"))]
use crate::protocol::Paint;
use crate::protocol::{
    ClipboardResult, Event, EventKind, FilesResult, ImageId, Layer, MenuCommand, NodeId,
    PathsResult, PickedFile, Placement, RequestId, RowCount, RowIndex, StartFailure, WindowId,
    WindowRole, encode_events,
};
#[cfg(any(test, feature = "test-support"))]
use crate::text_field::FieldInput;
use crate::text_field::{
    Changed, Field, FieldHost, finish_composition, finish_syllable, run_command,
};
use crate::tree::{BatchError, FieldChange, Node, RetainedTree, WindowTask};
use crate::wake::WakeSignal;

/// The function that gets each batch of events. It must not panic.
pub type OnEvent = Rc<dyn Fn(&[u8])>;

/// The function that gets a request while GPUI draws, as a batch with one event. It must give the answer
/// with [`Shim::apply`] before it returns, and it must not panic.
pub type OnRequest = Rc<dyn Fn(&[u8])>;

/// The function that the shim calls after another thread finished work. It must not panic.
pub type OnWake = Rc<dyn Fn()>;

/// The function that tells the platform if the process can end, after [`Terminate::Later`]. The shim
/// calls it with no GPUI context, because the platform can call GPUI from inside it.
pub type OnTerminateReply = Rc<dyn Fn(bool)>;

/// The answer to a platform that wants to end the process.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Terminate {
    Now,
    /// A person must answer first. The shim then calls [`OnTerminateReply`] one time.
    Later,
}

/// The place of the button "quit now" in the question. The other button is "wait".
const QUIT_NOW: usize = 1;

struct OpenWindow {
    id: WindowId,
    role: WindowRole,
    handle: AnyWindowHandle,
    view: EntityId,
}

#[derive(Default)]
struct State {
    tree: RetainedTree,
    /// A batch changed the tree, and these windows do not show it yet.
    redraw: Redraw,
    /// The number of batches that changed what a window shows.
    revision: u64,
    /// The window commands that wait for a GPUI context.
    tasks: Vec<WindowTask>,
    windows: Vec<OpenWindow>,
    /// The mouse moves and the scroll events that wait for the next frame, and the changes of the
    /// focus that wait until GPUI finished its draw.
    waiting: Vec<Event>,
    /// The nodes that get the focus when GPUI opened their window.
    focus_after_opening: HashMap<WindowId, NodeId>,
    /// The windows whose next frame sends the waiting events.
    awaited_frames: HashSet<gpui::WindowId>,
    /// The window that a person used last. It stays when another app becomes active.
    active_window: Option<WindowId>,
    /// The number of windows that GPUI opens now.
    opening: usize,
    ended: bool,
    /// The question before a close is open.
    asking: bool,
    /// The platform waits for the answer to [`Terminate::Later`].
    terminating: bool,
    /// Calls GPUI from [`Shim::should_terminate`], where the platform gives no context.
    gpui: Option<AsyncApp>,
    failure: Option<StartFailure>,
    /// The files of a drop in a browser, where GPUI has no paths for them.
    files_to_drop: Option<Vec<PickedFile>>,
    /// The images that GPUI cannot show, and that Scala knows about.
    failed_images: HashSet<ImageId>,
    /// Scala answers a request now. The frame that GPUI draws shows the answer.
    answering: bool,
    /// The children of each virtual list that must stay, as Scala knows them.
    kept_rows: HashMap<NodeId, Vec<NodeId>>,
    /// The actions that the items of the menus call.
    menu_actions: BTreeSet<String>,
    /// The ones of them that an element handles, as the menus show it.
    available_actions: BTreeSet<String>,
    /// A text field or the IME keeps the key that the platform handles now ([`Shim::refuse_key`]).
    refuses_key: bool,
    /// The size of each canvas, as Scala knows it.
    canvas_sizes: HashMap<NodeId, Size<gpui::Pixels>>,
    #[cfg(any(test, feature = "drawn-texts"))]
    drawn_texts: BTreeMap<WindowId, Vec<String>>,
    #[cfg(any(test, feature = "drawn-texts"))]
    drawn_focus: BTreeMap<WindowId, NodeId>,
    /// The number of frames of each window.
    #[cfg(any(test, feature = "test-support"))]
    frames_drawn: BTreeMap<WindowId, usize>,
    #[cfg(any(test, feature = "drawn-texts"))]
    drawn_images: HashSet<ImageId>,
    #[cfg(any(test, feature = "test-support"))]
    wake_count: u32,
}

/// The windows that must draw again.
#[derive(Debug, Default)]
struct Redraw {
    all: bool,
    windows: HashSet<WindowId>,
}

impl Redraw {
    fn is_empty(&self) -> bool {
        !self.all && self.windows.is_empty()
    }

    fn has(&self, window: WindowId) -> bool {
        self.all || self.windows.contains(&window)
    }

    /// `None` is all windows.
    fn add(&mut self, windows: Option<HashSet<WindowId>>) {
        match windows {
            Some(windows) => self.windows.extend(windows),
            None => self.all = true,
        }
    }
}

/// What a person does with files from another app over the window of a browser.
#[derive(Debug, Clone, PartialEq)]
pub enum FilesDrag {
    Enter,
    Move,
    Leave,
    Drop { files: Vec<PickedFile> },
}

/// One running app. All functions run on the User Interface (UI) thread.
pub struct Shim {
    state: RefCell<State>,
    /// What a person typed into each text field, and the cursor. It is not in `state`, because the shim
    /// changes a field while it reads the tree to build the elements.
    fields: RefCell<HashMap<NodeId, Field>>,
    on_event: OnEvent,
    on_wake: OnWake,
    on_request: OnRequest,
    on_app_end: OnAppEnd,
    on_terminate_reply: OnTerminateReply,
    wake_signal: Arc<WakeSignal>,
    file_chooser: OnceCell<FileChooser>,
}

impl Shim {
    /// `on_app_end` gets the GPUI context one time, when the app has no window left. The front end
    /// must end the event loop there, in the way of its platform.
    pub fn new(
        on_event: OnEvent,
        on_wake: OnWake,
        on_request: OnRequest,
        on_app_end: OnAppEnd,
        on_terminate_reply: OnTerminateReply,
    ) -> Rc<Self> {
        Rc::new(Self {
            state: RefCell::default(),
            fields: RefCell::default(),
            on_event,
            on_wake,
            on_request,
            on_app_end,
            on_terminate_reply,
            wake_signal: Arc::new(WakeSignal::new()),
            file_chooser: OnceCell::new(),
        })
    }

    /// Uses this function in place of the dialog of GPUI for files. The dialogs for folders and for the place of a
    /// new file are then unavailable. The front end for a browser calls it one time before [`Shim::launch`].
    pub fn use_file_chooser(&self, chooser: FileChooser) {
        let _ = self.file_chooser.set(chooser);
    }

    pub(crate) fn file_chooser(&self) -> Option<FileChooser> {
        self.file_chooser.get().cloned()
    }

    /// A person drags files from another app over the window, and GPUI does not tell about it. The front end for a
    /// browser calls it outside of each call of GPUI. It does nothing before [`Shim::launch`].
    pub fn drag_files_in(&self, step: FilesDrag, x: f32, y: f32) {
        let gpui = self.state.borrow().gpui.clone();
        let window = self.handles(|_| true).into_iter().next();
        let (Some(gpui), Some(window)) = (gpui, window) else {
            return;
        };
        let position = point(px(x), px(y));
        let events = match step {
            FilesDrag::Enter => vec![FileDropEvent::Entered {
                position,
                // A browser tells about the files only at the drop.
                paths: ExternalPaths(Default::default()),
            }],
            FilesDrag::Move => vec![FileDropEvent::Pending { position }],
            FilesDrag::Leave => vec![FileDropEvent::Exited],
            FilesDrag::Drop { files } => {
                self.state.borrow_mut().files_to_drop = Some(files);
                vec![FileDropEvent::Submit { position }, FileDropEvent::Exited]
            }
        };
        gpui.update(|cx| {
            for event in events {
                let _ = window.update(cx, |_view, window, cx| {
                    window.dispatch_event(PlatformInput::FileDrop(event), cx);
                });
            }
        });
        // No target accepted them.
        self.state.borrow_mut().files_to_drop = None;
    }

    /// Applies a batch of commands. A batch with an error changes nothing.
    ///
    /// The windows change after the event callback that Scala is in, or after the next one.
    pub fn apply(&self, batch: &[u8]) -> Result<(), BatchError> {
        let mut state = self.state.borrow_mut();
        let changes = state.tree.apply_batch(batch)?;
        if changes.redraw && !state.answering {
            state.redraw.add(changes.redraw_windows);
        }
        state.revision += u64::from(changes.redraw);
        state.tasks.extend(changes.tasks);
        let mut fields = self.fields.borrow_mut();
        for change in changes.fields {
            match change {
                FieldChange::Created { id } => {
                    fields.insert(id, Field::default());
                }
                FieldChange::TextSet { id, text } => {
                    if let Some(field) = fields.get_mut(&id) {
                        field.set_text(text);
                    }
                }
            }
        }
        Ok(())
    }

    /// Shows soon what Scala changed outside a callback. The front end calls it after
    /// [`Shim::apply`] when Scala does not wait for a callback, as in a browser.
    ///
    /// It does nothing before [`Shim::launch`], which shows the first tree. Inside a callback it is
    /// not necessary, and the task then finds nothing to do.
    pub fn show_soon(self: &Rc<Self>) {
        let gpui = {
            let state = self.state.borrow();
            let changed = !state.redraw.is_empty() || !state.tasks.is_empty();
            state.gpui.clone().filter(|_| changed)
        };
        if let Some(gpui) = gpui {
            let shim = self.clone();
            gpui.spawn(async move |cx| cx.update(|cx| shim.after_callback(cx)))
                .detach();
        }
    }

    /// If a person must answer the question before the app closes.
    pub fn asks_before_close(&self) -> bool {
        let state = self.state.borrow();
        !state.ended && !state.tree.has_quit() && state.tree.close_question().is_some()
    }

    /// Tells Scala that the app has nothing to show, and ends the app. The front end calls it in
    /// place of [`Shim::launch`] when its platform cannot start the app.
    pub fn start_failed(self: &Rc<Self>, failure: StartFailure, cx: &mut App) {
        {
            let mut state = self.state.borrow_mut();
            state.failure = Some(failure.clone());
            if state.gpui.is_none() {
                // The app was not launched, so the windows of the first batch must not open now.
                state.tasks.clear();
            }
        }
        self.send(Event::StartFailed { failure }, cx);
        self.end_later(cx);
    }

    /// Other threads use it to wake this app. The front end must call `WakeSignal::end` before the
    /// GPUI app goes away.
    pub fn wake_signal(&self) -> &Arc<WakeSignal> {
        &self.wake_signal
    }

    /// Why a window did not open, if that happened.
    pub fn failure(&self) -> Option<StartFailure> {
        self.state.borrow().failure.clone()
    }

    /// Opens the windows of the first batch. GPUI calls it when the app is ready.
    pub fn launch(self: &Rc<Self>, cx: &mut App) {
        self.state.borrow_mut().gpui = Some(cx.to_async());
        cx.on_window_closed({
            let shim = self.clone();
            move |cx, id| shim.window_closed(id, cx)
        })
        .detach();
        cx.intercept_keystrokes({
            let shim = self.clone();
            move |event, window, cx| {
                if !stop_drag(event, window, cx)
                    && !shim.press_layer_key(&event.keystroke, window, cx)
                    && !press_tab(event, window, cx)
                {
                    shim.press_shortcut(&event.keystroke, window, cx);
                }
            }
        })
        .detach();
        menus::listen(self, cx);
        // GPUI calls it before the process ends, for example for a quit from the Dock. It does not
        // call `on_window_closed` then.
        cx.on_app_quit({
            let shim = self.clone();
            move |cx| {
                shim.app_quits(cx);
                std::future::ready(())
            }
        })
        .detach();
        // GPUI calls this function outside `App::update`, so it runs no deferred function after it.
        // A task of the event loop has `App::update`.
        let shim = self.clone();
        cx.spawn(async move |cx| {
            cx.update(|cx| {
                shim.after_callback(cx);
                shim.end_later(cx);
            });
        })
        .detach();
        let shim = self.clone();
        cx.spawn(async move |cx| {
            while shim.wake_signal.next().await {
                cx.update(|cx| shim.woken(cx));
            }
        })
        .detach();
    }

    fn woken(self: &Rc<Self>, cx: &mut App) {
        #[cfg(any(test, feature = "test-support"))]
        {
            self.state.borrow_mut().wake_count += 1;
        }
        // They came before the work was done, and Scala can remove their nodes now.
        self.send_waiting(cx);
        (self.on_wake)();
        self.after_callback(cx);
    }

    fn send(self: &Rc<Self>, event: Event, cx: &mut App) {
        let mut events = self.take_waiting();
        events.push(event);
        (self.on_event)(&encode_events(&events));
        self.after_callback(cx);
    }

    fn send_waiting(self: &Rc<Self>, cx: &mut App) {
        let events = self.take_waiting();
        if !events.is_empty() {
            (self.on_event)(&encode_events(&events));
            self.after_callback(cx);
        }
    }

    /// In a browser, Scala can change the tree at each time. So a node can be gone, or can have no
    /// listener any more, and then Scala has no handler for the event.
    fn take_waiting(&self) -> Vec<Event> {
        let mut state = self.state.borrow_mut();
        let mut events = std::mem::take(&mut state.waiting);
        events.retain(|event| {
            event
                .target()
                .is_none_or(|(node, kind)| state.tree.listens(node, kind))
        });
        events
    }

    /// Keeps an event until the next frame. When the window closes before that, `WindowClosed` sends
    /// it.
    fn send_with_next_frame(self: &Rc<Self>, event: Event, window: &Window) {
        let id = window.window_handle().window_id();
        let is_first = {
            let mut state = self.state.borrow_mut();
            state.waiting.push(event);
            state.awaited_frames.insert(id)
        };
        // Another window can have no frames, for example because it is minimized. So each one has its own function.
        if is_first {
            let shim = self.clone();
            window.on_next_frame(move |_window, cx| {
                shim.state.borrow_mut().awaited_frames.remove(&id);
                shim.send_waiting(cx);
            });
        }
    }

    /// Keeps a change of the focus until GPUI finished its draw, because GPUI tells the shim about it
    /// during the draw.
    ///
    /// GPUI calls the listeners in the order in which they were added. Scala gets the node that lost
    /// the focus first.
    fn send_after_draw(self: &Rc<Self>, event: Event, cx: &mut App) {
        {
            let waiting = &mut self.state.borrow_mut().waiting;
            let at = match (&event, waiting.last()) {
                (Event::Blur { node: old }, Some(Event::Focus { node: new })) if old != new => {
                    waiting.len() - 1
                }
                _ => waiting.len(),
            };
            waiting.insert(at, event);
        }
        let shim = self.clone();
        cx.defer(move |cx| shim.send_waiting(cx));
    }

    /// Shows what Scala changed during a callback.
    fn after_callback(self: &Rc<Self>, cx: &mut App) {
        let (views, tasks) = {
            let mut state = self.state.borrow_mut();
            let redraw = std::mem::take(&mut state.redraw);
            let views: Vec<EntityId> = (state.windows.iter())
                .filter(|window| redraw.has(window.id))
                .map(|window| window.view)
                .collect();
            (views, std::mem::take(&mut state.tasks))
        };
        for view in views {
            cx.notify(view);
        }
        if !tasks.is_empty() {
            let shim = self.clone();
            // GPUI takes a window out of the app while the window handles an event. The deferred
            // function runs after GPUI put it back, so it can also close that window.
            cx.defer(move |cx| {
                for task in tasks {
                    shim.run_task(task, cx);
                }
                shim.end_without_windows(cx);
            });
        }
    }

    fn handles(&self, accepts: impl Fn(&OpenWindow) -> bool) -> Vec<AnyWindowHandle> {
        self.state
            .borrow()
            .windows
            .iter()
            .filter(|window| accepts(window))
            .map(|window| window.handle)
            .collect()
    }

    fn run_task(self: &Rc<Self>, task: WindowTask, cx: &mut App) {
        match task {
            WindowTask::Open { id } => self.open(id, cx),
            WindowTask::Close { id } => {
                close(self.handles(|window| window.id == id), cx);
                self.state.borrow_mut().focus_after_opening.remove(&id);
                // No other window draws for this change.
                self.forget_gone_nodes();
            }
            WindowTask::SetTitle { id, title } => {
                set_title(self.handles(|window| window.id == id), &title, cx);
            }
            WindowTask::Focus { id } => self.focus(id, cx),
            WindowTask::BringToFront { id } => {
                // A window that GPUI still opens comes to the front by itself.
                for handle in self.handles(|window| window.id == id) {
                    let _ = handle.update(cx, |_view, window, _cx| window.activate_window());
                }
            }
            WindowTask::Quit => close(self.handles(|_| true), cx),
            WindowTask::ReleaseImage { id, source } => {
                self.state.borrow_mut().failed_images.remove(&id);
                images::release(id, source, cx);
            }
            WindowTask::WriteClipboard { text } => {
                if crate::clipboard_is_available() {
                    cx.write_to_clipboard(ClipboardItem::new_string(text));
                } else {
                    crate::warn("This page has no clipboard. A page needs HTTPS for it.");
                }
            }
            WindowTask::ReadClipboard { request } => self.read_clipboard(request, cx),
            WindowTask::ShowMenus => {
                {
                    let mut state = self.state.borrow_mut();
                    state.menu_actions = menus::called_actions(state.tree.menus());
                }
                let available = self.find_available_actions(cx);
                self.state.borrow_mut().available_actions = available;
                self.show_menus(cx);
            }
            WindowTask::CheckMenus => {
                let available = self.find_available_actions(cx);
                if self.replace_available_actions(available) {
                    self.show_menus(cx);
                }
            }
            WindowTask::ChoosePaths {
                request,
                kind,
                options,
            } => dialogs::choose_paths(self, request, kind, options, cx),
            WindowTask::ChooseSavePath { request, options } => {
                dialogs::choose_save_path(self, request, options, cx);
            }
            WindowTask::Ask => self.ask_in_main_window(cx),
        }
    }

    /// Forgets what the shim keeps for nodes that Scala removed.
    fn forget_gone_nodes(&self) {
        let state = &mut *self.state.borrow_mut();
        let tree = &state.tree;
        (self.fields.borrow_mut()).retain(|id, _| tree.is_text_field(*id));
        (state.kept_rows).retain(|id, _| tree.node(*id).is_some());
        (state.canvas_sizes).retain(|id, _| tree.node(*id).is_some());
    }

    /// A browser can ask the person first, so the answer can take a long time.
    fn read_clipboard(self: &Rc<Self>, request: RequestId, cx: &mut App) {
        let item = cx.read_from_clipboard_async();
        let shim = self.clone();
        cx.spawn(async move |cx| {
            let result = match item.await {
                Ok(item) => item
                    .and_then(|item| item.text())
                    .map_or(ClipboardResult::NoText, |text| ClipboardResult::Text {
                        text,
                    }),
                Err(ClipboardReadError::UnsupportedContent) => ClipboardResult::NoText,
                Err(ClipboardReadError::Unavailable) => ClipboardResult::Unavailable,
                Err(ClipboardReadError::Denied(message)) => ClipboardResult::Denied { message },
            };
            cx.update(|cx| shim.send(Event::ClipboardRead { request, result }, cx));
        })
        .detach();
    }

    pub(crate) fn paths_chosen(
        self: &Rc<Self>,
        request: RequestId,
        result: PathsResult,
        cx: &mut App,
    ) {
        self.send(Event::PathsChosen { request, result }, cx);
    }

    pub(crate) fn files_chosen(
        self: &Rc<Self>,
        request: RequestId,
        result: FilesResult,
        cx: &mut App,
    ) {
        self.send(Event::FilesChosen { request, result }, cx);
    }

    fn show_menus(&self, cx: &mut App) {
        let state = self.state.borrow();
        menus::show(&state.tree, &state.available_actions, cx);
    }

    /// The window that a menu item is for: the one that was active last, or the main one.
    fn menu_window(&self) -> Option<WindowId> {
        let state = self.state.borrow();
        let main = || (state.windows.iter()).find(|window| window.role == WindowRole::Main);
        (state.windows.iter())
            .find(|window| Some(window.id) == state.active_window)
            .or_else(main)
            .or(state.windows.first())
            .map(|window| window.id)
    }

    fn menu_handle(&self) -> Option<WindowHandle<RootView>> {
        let id = self.menu_window()?;
        let handle = self.handles(|window| window.id == id).into_iter().next()?;
        handle.downcast::<RootView>()
    }

    /// The window that ends the app.
    fn main_handle(&self) -> Option<AnyWindowHandle> {
        (self
            .handles(|window| window.role == WindowRole::Main)
            .into_iter())
        .next()
    }

    /// Another window can be the one for the menus now.
    fn check_menus_soon(self: &Rc<Self>, cx: &mut App) {
        if !self.state.borrow().menu_actions.is_empty() {
            let shim = self.clone();
            cx.defer(move |cx| shim.run_task(WindowTask::CheckMenus, cx));
        }
    }

    /// `true` means that the window has the keyboard now.
    fn activation_changed(self: &Rc<Self>, id: WindowId, is_active: bool, cx: &mut App) {
        if is_active {
            self.state.borrow_mut().active_window = Some(id);
            self.check_menus_soon(cx);
        }
    }

    fn find_available_actions(&self, cx: &mut App) -> BTreeSet<String> {
        let found = self.menu_handle().and_then(|handle| {
            (handle.update(cx, |view, window, _cx| self.available_in(view, window))).ok()
        });
        found.unwrap_or_default()
    }

    /// `true` means that an item becomes gray or stops to be gray.
    fn replace_available_actions(&self, available: BTreeSet<String>) -> bool {
        let state = &mut *self.state.borrow_mut();
        let has_changed = state.available_actions != available;
        state.available_actions = available;
        has_changed
    }

    /// The actions of the menus that an element of this window handles now.
    fn available_in(&self, view: &RootView, window: &Window) -> BTreeSet<String> {
        let state = self.state.borrow();
        let start = view.start_of_actions(&state.tree, window);
        (state.menu_actions.iter())
            .filter(|action| {
                start.is_some_and(|start| menus::handler_of(&state.tree, start, action).is_some())
            })
            .cloned()
            .collect()
    }

    /// Makes the menus again when an item becomes gray or stops to be gray. The window calls it for each
    /// frame, because the focus changes what an element handles. The frame of another window changes nothing, or
    /// the 2 windows would make each other draw without an end.
    fn check_menus(self: &Rc<Self>, view: &RootView, window: &Window, cx: &mut App) {
        if self.state.borrow().menu_actions.is_empty() || self.menu_window() != Some(view.window) {
            return;
        }
        let available = self.available_in(view, window);
        if self.replace_available_actions(available) {
            let shim = self.clone();
            // GPUI draws now.
            cx.defer(move |cx| shim.show_menus(cx));
        }
    }

    /// A menu item called an action. The element that handles it is the same one as for a key binding.
    pub(crate) fn call_from_menu(self: &Rc<Self>, action: &str, cx: &mut App) {
        let Some(handle) = self.menu_handle().filter(|_| !self.state.borrow().asking) else {
            return;
        };
        let node = handle.update(cx, |view, window, cx| {
            let node = {
                let tree = &self.state.borrow().tree;
                (view.start_of_actions(tree, window))
                    .and_then(|start| menus::handler_of(tree, start, action))
            };
            let focused = view.handles.focused(window);
            if let Some(focused) = focused.filter(|_| node.is_some()) {
                finish_composition(self, focused, window, cx);
            }
            node
        });
        if let Ok(Some(node)) = node {
            let action = action.to_owned();
            self.send(Event::ActionCalled { node, action }, cx);
        }
    }

    pub(crate) fn run_menu_command(self: &Rc<Self>, command: MenuCommand, cx: &mut App) {
        match command {
            MenuCommand::Hide => return cx.hide(),
            MenuCommand::HideOthers => return cx.hide_other_apps(),
            MenuCommand::ShowAll => return cx.unhide_other_apps(),
            // The same as the close button, for all windows.
            MenuCommand::Quit if !self.has_question() => {
                return close(self.handles(|_| true), cx);
            }
            MenuCommand::Quit => return self.ask_in_main_window(cx),
            _ => {}
        }
        let Some(handle) = self.menu_handle() else {
            return;
        };
        // The window can be gone.
        let _ = AnyWindowHandle::from(handle).update(cx, |_view, window, cx| {
            if let Some(command) = menus::field_command(command) {
                let focused = self.focused_field(window, cx);
                // Another window has the keyboard while a file dialog is active.
                if let Some(field) = focused.filter(|_| window.is_window_active()) {
                    run_command(self, field, command, window, cx);
                }
            } else {
                menus::run_in_window(self, command, window, cx);
            }
        });
    }

    fn focused_field(&self, window: &Window, cx: &App) -> Option<NodeId> {
        let focused = Some(window.focused(cx)?);
        (self.fields.borrow().iter())
            .find(|(_, field)| field.focus == focused)
            .map(|(id, _)| *id)
    }

    /// A text field or the IME keeps this key, or a question is open. When the window does not use the key,
    /// the platform gives it to the menus, directly after this function and before its next event. Then the
    /// item with this key must do nothing.
    fn refuse_key(self: &Rc<Self>, cx: &mut App) {
        if self.state.borrow().tree.menus().is_empty() {
            return;
        }
        self.state.borrow_mut().refuses_key = true;
        let shim = self.clone();
        cx.spawn(async move |_cx| shim.state.borrow_mut().refuses_key = false)
            .detach();
    }

    pub(crate) fn refuses_key(&self) -> bool {
        self.state.borrow().refuses_key
    }

    fn focus(self: &Rc<Self>, node: NodeId, cx: &mut App) {
        let window = self.state.borrow().tree.window_of(node);
        if let Some(id) = window.filter(|&id| self.handles(|open| open.id == id).is_empty()) {
            // An app can open a window and give it the focus in one batch.
            self.state.borrow_mut().focus_after_opening.insert(id, node);
            return;
        }
        self.update_views(
            |open| Some(open.id) == window,
            cx,
            |view, window, cx| {
                view.focus(node, window, cx);
            },
        );
    }

    fn update_views(
        &self,
        accepts: impl Fn(&OpenWindow) -> bool,
        cx: &mut App,
        update: impl Fn(&mut RootView, &mut Window, &mut Context<RootView>),
    ) {
        for handle in self.handles(accepts) {
            if let Some(handle) = handle.downcast::<RootView>() {
                // A window that closed before needs no update.
                let _ = handle.update(cx, |view, window, cx| update(view, window, cx));
            }
        }
    }

    /// Asks Scala for the rows that a virtual list needs in this frame, when the tree does not have them.
    ///
    /// GPUI draws now, and the shim holds no borrow of its state, so Scala can change the tree. `busy` has
    /// the nodes whose row must stay because something happens in it now.
    fn ask_for_rows(
        self: &Rc<Self>,
        list: NodeId,
        visible: &Range<usize>,
        busy: &[NodeId],
        cx: &mut App,
    ) {
        let request = {
            let state = self.state.borrow();
            let Some(Node::VirtualList(node)) = state.tree.node(list) else {
                return;
            };
            let fields = self.fields.borrow();
            let used = (fields.iter())
                .filter(|(_, field)| field.is_used)
                .map(|(id, _)| id);
            let used: HashSet<NodeId> = (used.chain(busy))
                .filter_map(|id| state.tree.child_with(list, *id))
                .collect();
            let keep: Vec<NodeId> = (node.children.iter().copied())
                .filter(|child| used.contains(child))
                .collect();
            let kept = state.kept_rows.get(&list).map_or(&[][..], Vec::as_slice);
            needed_rows(node, visible, &keep, kept).map(|rows| (rows, keep))
        };
        let Some((rows, keep)) = request else { return };
        {
            let mut state = self.state.borrow_mut();
            state.kept_rows.insert(list, keep.clone());
        }
        let event = Event::RowsNeeded {
            node: list,
            first: RowIndex::new(rows.start as u32).unwrap_or_default(),
            count: RowCount::new(rows.len() as u32).unwrap_or_default(),
            keep,
        };
        self.request(event, cx);
    }

    /// Asks Scala for something that the frame needs which GPUI draws now. After it, the tree has the
    /// answer.
    fn request(self: &Rc<Self>, event: Event, cx: &mut App) {
        self.state.borrow_mut().answering = true;
        (self.on_request)(&encode_events(&[event]));
        let has_tasks = {
            let mut state = self.state.borrow_mut();
            state.answering = false;
            !state.tasks.is_empty()
        };
        if has_tasks {
            // For example an image that no row shows any more. GPUI does no task during its draw.
            let shim = self.clone();
            cx.defer(move |cx| shim.after_callback(cx));
        }
    }

    /// Tells Scala about the action of a key binding, and stops the event, so no node gets the key. GPUI
    /// calls it for each key, before the nodes and the text field get the key.
    ///
    /// GPUI has key bindings too, but it takes their keys away from a text field and from the Input Method
    /// Editor (IME), and with no focus it finds no node.
    fn press_shortcut(self: &Rc<Self>, keystroke: &Keystroke, window: &mut Window, cx: &mut App) {
        if window.has_active_prompt() || self.field_takes_key(keystroke, window, cx) {
            self.refuse_key(cx);
            return;
        }
        let Some(Some(view)) = window.root::<RootView>() else {
            return;
        };
        let focused = view.read(cx).handles.focused(window);
        let called = {
            let tree = &self.state.borrow().tree;
            let start = view.read(cx).start_of_actions(tree, window);
            start.and_then(|node| called_action(tree, node, keystroke, cx.platform_info().is_mac()))
        };
        if let Some((node, action)) = called {
            if let Some(focused) = focused {
                finish_syllable(self, focused, window);
            }
            cx.stop_propagation();
            self.send(Event::ActionCalled { node, action }, cx);
        }
    }

    /// Handles a key for the popup or the menu on top. GPUI calls it for each key, before the nodes and the
    /// text field get the key. `true` means that no other part of the shim looks at the key.
    fn press_layer_key(
        self: &Rc<Self>,
        keystroke: &Keystroke,
        window: &mut Window,
        cx: &mut App,
    ) -> bool {
        let Some(Some(view)) = window.root::<RootView>() else {
            return false;
        };
        let (layers, focused) = {
            let handles = &view.read(cx).handles;
            (handles.layers().to_vec(), handles.focused(window))
        };
        let Some(&top) = layers.last() else {
            return false;
        };
        if window.has_active_prompt() || self.field_takes_key(keystroke, window, cx) {
            return false;
        }
        let has_shift = keystroke.modifiers == Modifiers::shift();
        let key = match keystroke.key.as_str() {
            "tab" if has_shift => "up",
            "tab" => "down",
            key => key,
        };
        if keystroke.modifiers != Modifiers::none() && !(has_shift && keystroke.key == "tab") {
            return false;
        }
        if key == "escape" {
            let dismissed = (layers.iter().rev().copied())
                .find(|&id| self.state.borrow().tree.listens(id, EventKind::Dismiss));
            let Some(node) = dismissed else { return false };
            if let Some(focused) = focused {
                finish_syllable(self, focused, window);
            }
            cx.stop_propagation();
            self.send(Event::Dismissed { node }, cx);
            return true;
        }
        let items = {
            let tree = &self.state.borrow().tree;
            match tree.layer(top) {
                Layer::Menu { .. } => tree.menu_items(top),
                Layer::InLayout | Layer::Popup { .. } | Layer::Tooltip => return false,
            }
        };
        let at = focused.and_then(|node| items.iter().position(|&item| item == node));
        let last = items.len().saturating_sub(1);
        let next = match (key, at) {
            ("down", Some(at)) if at < last => at + 1,
            ("down", _) | ("home", _) => 0,
            ("up", Some(at)) if at > 0 => at - 1,
            ("up", _) | ("end", _) => last,
            // GPUI clicks the item, and no key binding of the app takes the key away.
            ("enter" | "space", Some(at)) => {
                return self
                    .state
                    .borrow()
                    .tree
                    .listens(items[at], EventKind::Click);
            }
            _ => return false,
        };
        cx.stop_propagation();
        if let Some(&item) = items.get(next) {
            view.update(cx, |view, cx| view.focus(item, window, cx));
        }
        true
    }

    /// What a person drags now.
    fn dragged(&self, window: &Window, cx: &App) -> Option<Drag> {
        let view = window.root::<RootView>()??;
        (view.read(cx).dragged.clone()).filter(|_| cx.has_active_drag())
    }

    /// The node that a person drags now.
    fn dragged_node(&self, window: &Window, cx: &App) -> Option<NodeId> {
        match self.dragged(window, cx)? {
            Drag::Node(dragged) => Some(dragged.source),
            Drag::Files(_) => None,
        }
    }

    fn has_question(&self) -> bool {
        self.state.borrow().tree.close_question().is_some()
    }

    /// The answer to the close button.
    pub(crate) fn should_close(self: &Rc<Self>, window: &mut Window, cx: &mut App) -> bool {
        let extra = {
            let state = self.state.borrow();
            let handle = window.window_handle();
            (state.windows.iter())
                .find(|open| open.handle == handle && open.role == WindowRole::Extra)
                .map(|open| open.id)
        };
        if let Some(id) = extra {
            // Scala closed it already when the tree does not have it.
            let closes = self.state.borrow().tree.window(id).is_none();
            if !closes {
                let shim = self.clone();
                // Scala can close the window at once, and the platform still waits for this answer.
                cx.spawn(async move |cx| {
                    cx.update(|cx| shim.send(Event::WindowCloseRequested { id }, cx));
                })
                .detach();
            }
            return closes;
        }
        let closes = !self.has_question();
        if !closes {
            self.ask(window, cx);
        }
        closes
    }

    /// The question is about the end of the app. An extra window can close at each time, and the question with it.
    fn ask_in_main_window(self: &Rc<Self>, cx: &mut App) {
        if let Some(window) = self.main_handle() {
            let _ = window.update(cx, |_view, window, cx| self.ask(window, cx));
        }
    }

    /// Shows the question. It does nothing while the question is open, or when no question is set.
    fn ask(self: &Rc<Self>, window: &mut Window, cx: &mut App) {
        let question = {
            let mut state = self.state.borrow_mut();
            let question = state.tree.close_question().filter(|_| !state.asking);
            let question = question.cloned();
            state.asking |= question.is_some();
            question
        };
        let Some(question) = question else { return };
        // After a quit from the Dock, other windows can cover this one, or it can be minimized.
        cx.activate(true);
        window.activate_window();
        // The first button gets the Return key on macOS, so it is the one that loses nothing.
        let answer = window.prompt(
            PromptLevel::Warning,
            &question.message,
            Some(&question.detail),
            &[
                PromptButton::ok(question.wait_label),
                PromptButton::new(question.quit_label),
            ],
            cx,
        );
        let shim = self.clone();
        cx.spawn(async move |cx| {
            let answer = answer.await;
            cx.update(|cx| shim.answered(answer.ok(), cx));
        })
        .detach();
    }

    /// `answer` is the place of the button. It is `None` when the window went away with the question.
    fn answered(self: &Rc<Self>, answer: Option<usize>, cx: &mut App) {
        {
            let mut state = self.state.borrow_mut();
            state.asking = false;
            // The layer behind a question that GPUI drew must go away.
            state.redraw.all = true;
        }
        // GPUI gave the focus back that the node before the question had.
        self.update_views(|_| true, cx, RootView::focus_after_question);
        let terminating = self.state.borrow().terminating;
        match answer {
            None => self.after_callback(cx),
            Some(QUIT_NOW) if terminating => self.reply_to_terminate(true, cx),
            Some(QUIT_NOW) => close(self.handles(|_| true), cx),
            // The work ended while the question was open.
            Some(_) if terminating && !self.has_question() => self.reply_to_terminate(true, cx),
            Some(_) => {
                if terminating {
                    self.reply_to_terminate(false, cx);
                }
                self.send(Event::CloseDelayed, cx);
            }
        }
    }

    /// The platform wants to end the process, for example for a quit from the Dock or a logout. The
    /// front end calls it outside a GPUI context.
    pub fn should_terminate(self: &Rc<Self>) -> Terminate {
        let gpui = self.state.borrow().gpui.clone();
        let window = self.main_handle();
        match (gpui, window) {
            (Some(mut gpui), Some(window)) if self.has_question() => {
                let _ = window.update(&mut gpui, |_view, window, cx| self.ask(window, cx));
                let mut state = self.state.borrow_mut();
                // Without an open question, nobody would answer the platform.
                state.terminating = state.asking;
                if state.asking {
                    Terminate::Later
                } else {
                    Terminate::Now
                }
            }
            _ => Terminate::Now,
        }
    }

    /// A task of the event loop has no GPUI context while it does not call `update`.
    fn reply_to_terminate(self: &Rc<Self>, ends: bool, cx: &mut App) {
        self.state.borrow_mut().terminating = false;
        let shim = self.clone();
        cx.spawn(async move |_cx| (shim.on_terminate_reply)(ends))
            .detach();
    }

    fn open(self: &Rc<Self>, id: WindowId, cx: &mut App) {
        let node = self.state.borrow().tree.window(id).cloned();
        // A later command of the same batch closed the window.
        let Some(node) = node else { return };

        let content = size(
            px(node.options.width.value()),
            px(node.options.height.value()),
        );
        let (bounds, display_id) = self.place_of(node.role, content, cx);
        let options = WindowOptions {
            window_bounds: Some(WindowBounds::Windowed(bounds)),
            display_id,
            window_min_size: (node.options.minimum)
                .map(|minimum| size(px(minimum.width.value()), px(minimum.height.value()))),
            titlebar: Some(TitlebarOptions {
                title: Some(node.options.title.into()),
                ..Default::default()
            }),
            ..Default::default()
        };
        self.state.borrow_mut().opening += 1;
        let window = cx.open_window(options, {
            let shim = self.clone();
            move |window, cx| {
                window.on_window_should_close(cx, {
                    let shim = shim.clone();
                    move |window, cx| shim.should_close(window, cx)
                });
                let start = cx.background_executor().now();
                cx.new(|cx: &mut Context<RootView>| {
                    cx.observe_window_activation(window, |view, window, cx| {
                        (view.shim).activation_changed(view.window, window.is_window_active(), cx);
                    })
                    .detach();
                    RootView {
                        shim,
                        window: id,
                        too_deep: false,
                        too_many_layers: false,
                        has_deep_rows: false,
                        handles: Handles::default(),
                        drawn_revision: 0,
                        focus_after_question: None,
                        open_layers: Vec::new(),
                        checks_layers: false,
                        dragged: None,
                        clock: Box::new(move |cx| cx.background_executor().now() - start),
                    }
                })
            }
        });
        let shim = self.clone();
        cx.spawn(async move |cx| {
            let window = window.await;
            cx.update(|cx| {
                shim.state.borrow_mut().opening -= 1;
                match window {
                    Ok(handle) => shim.window_opened(id, handle, cx),
                    Err(error) => shim.window_failed(id, format!("{error:#}"), cx),
                }
            });
        })
        .detach();
    }

    /// Where a new window opens, and on which screen. The main one is in the center, and an extra one is beside the
    /// window that was active last.
    fn place_of(
        &self,
        role: WindowRole,
        content: Size<gpui::Pixels>,
        cx: &mut App,
    ) -> (Bounds<gpui::Pixels>, Option<DisplayId>) {
        let center = Bounds::centered(None, content, cx);
        if role == WindowRole::Main {
            return (center, None);
        }
        let opening = self.state.borrow().opening;
        let base = self.menu_handle().and_then(|handle| {
            let found = handle.update(cx, |_view, window, cx| {
                (window.bounds(), window.display(cx))
            });
            let (bounds, display) = found.ok()?;
            Some((bounds.origin, opening + 1, display?))
        });
        // The main window opens at the same time, in the center.
        let base = base.or_else(|| Some((center.origin, opening, cx.primary_display()?)));
        match base {
            Some((origin, steps, display)) => (
                beside(origin, steps, content, display.visible_bounds()),
                Some(display.id()),
            ),
            None => (center, None),
        }
    }

    fn window_opened(self: &Rc<Self>, id: WindowId, handle: WindowHandle<RootView>, cx: &mut App) {
        let opened = {
            let state = self.state.borrow();
            state
                .tree
                .window(id)
                .filter(|_| !state.tree.has_quit())
                .map(|window| (window.role, window.options.title.clone()))
        };
        let view = handle.update(cx, |_view, window, cx| {
            match &opened {
                Some((_, title)) => window.set_window_title(title),
                // Scala closed the window or quit while GPUI opened it. Scala does not know that
                // it opened, so it gets no event.
                None => window.remove_window(),
            }
            cx.entity_id()
        });
        if let (Ok(view), Some((role, _))) = (view, opened) {
            {
                let mut state = self.state.borrow_mut();
                state.windows.push(OpenWindow {
                    id,
                    role,
                    handle: handle.into(),
                    view,
                });
                // A batch can have changed the tree after GPUI drew the window.
                state.redraw.windows.insert(id);
            }
            // macOS does not bring an app to the front that has no window. An extra window must not take the
            // keyboard away from another app.
            if role == WindowRole::Main {
                cx.activate(true);
            }
            let focused = self.state.borrow_mut().focus_after_opening.remove(&id);
            if let Some(node) = focused {
                self.focus(node, cx);
            }
            self.send(Event::WindowOpened { id }, cx);
        }
    }

    fn window_failed(self: &Rc<Self>, id: WindowId, message: String, cx: &mut App) {
        let role = self.state.borrow().tree.window(id).map(|node| node.role);
        match role {
            Some(WindowRole::Main) => {
                self.start_failed(StartFailure::WindowNotOpened { id, message }, cx);
            }
            Some(WindowRole::Extra) => self.send(Event::WindowNotOpened { id, message }, cx),
            // Scala closed it in the meantime.
            None => {}
        }
        self.end_later(cx);
    }

    fn window_closed(self: &Rc<Self>, id: gpui::WindowId, cx: &mut App) {
        let closed = {
            let mut state = self.state.borrow_mut();
            let at = state
                .windows
                .iter()
                .position(|window| window.handle.window_id() == id);
            state.awaited_frames.remove(&id);
            at.map(|at| state.windows.remove(at).id)
        };
        self.check_menus_soon(cx);
        if let Some(id) = closed {
            self.send(Event::WindowClosed { id }, cx);
        }
        self.end_later(cx);
    }

    /// The process ends after this function, so it is the last chance to tell Scala.
    fn app_quits(self: &Rc<Self>, cx: &mut App) {
        let windows = {
            let mut state = self.state.borrow_mut();
            state.ended = true;
            std::mem::take(&mut state.windows)
        };
        self.wake_signal.end();
        for window in windows {
            self.send(Event::WindowClosed { id: window.id }, cx);
        }
    }

    /// Checks for the end after the tasks that wait now, because one of them can open a window.
    fn end_later(self: &Rc<Self>, cx: &mut App) {
        let shim = self.clone();
        cx.defer(move |cx| shim.end_without_windows(cx));
    }

    fn end_without_windows(self: &Rc<Self>, cx: &mut App) {
        let (ends, terminating) = {
            let mut state = self.state.borrow_mut();
            let ends = !state.ended && state.opening == 0 && cx.windows().is_empty();
            state.ended |= ends;
            (ends, state.terminating)
        };
        if ends {
            self.wake_signal.end();
            if terminating {
                // The platform waits in its own loop, and it ends the process after the reply.
                self.reply_to_terminate(true, cx);
            } else {
                (self.on_app_end)(cx);
            }
        }
    }

    /// The texts of the last frame of the first window. So a test sees that the window was drawn again.
    #[cfg(any(test, feature = "drawn-texts"))]
    pub fn drawn_texts(&self) -> Vec<String> {
        let state = self.state.borrow();
        let first = state.drawn_texts.first_key_value();
        first.map_or(Vec::new(), |(_, texts)| texts.clone())
    }

    /// The node that had the focus in the last frame of the first window.
    #[cfg(any(test, feature = "drawn-texts"))]
    pub fn drawn_focus(&self) -> Option<NodeId> {
        let state = self.state.borrow();
        let (first, _) = state.drawn_texts.first_key_value()?;
        state.drawn_focus.get(first).copied()
    }

    /// The same for each window.
    #[cfg(any(test, feature = "test-support"))]
    pub fn drawn_texts_of(&self, window: WindowId) -> Vec<String> {
        let state = self.state.borrow();
        state.drawn_texts.get(&window).cloned().unwrap_or_default()
    }

    #[cfg(any(test, feature = "test-support"))]
    pub fn drawn_focus_of(&self, window: WindowId) -> Option<NodeId> {
        self.state.borrow().drawn_focus.get(&window).copied()
    }

    /// The number of frames of a window.
    #[cfg(any(test, feature = "test-support"))]
    pub fn frames_of(&self, window: WindowId) -> usize {
        let state = self.state.borrow();
        state.frames_drawn.get(&window).copied().unwrap_or_default()
    }

    /// The window that was active last.
    #[cfg(any(test, feature = "test-support"))]
    pub fn active_window(&self) -> Option<WindowId> {
        self.state.borrow().active_window
    }

    /// The window of GPUI.
    #[cfg(any(test, feature = "test-support"))]
    pub(crate) fn window_handle(&self, id: WindowId) -> Option<AnyWindowHandle> {
        self.handles(|window| window.id == id).into_iter().next()
    }

    #[cfg(any(test, feature = "drawn-texts"))]
    fn add_drawn_texts(&self, window: WindowId, texts: impl IntoIterator<Item = String>) {
        let mut state = self.state.borrow_mut();
        state.drawn_texts.entry(window).or_default().extend(texts);
    }

    /// The images of the last frame that are ready, in the order of their IDs.
    #[cfg(any(test, feature = "drawn-texts"))]
    pub fn drawn_images(&self) -> Vec<u64> {
        let mut images: Vec<u64> = (self.state.borrow().drawn_images.iter())
            .map(|id| id.0)
            .collect();
        images.sort_unstable();
        images
    }

    /// The text of a text field, its selection from the anchor to the cursor, and the text of the Input
    /// Method Editor (IME) that is not finished. The places count UTF-16 code units, as in Scala.
    #[cfg(any(test, feature = "drawn-texts"))]
    pub fn field_state(&self, node: NodeId) -> Option<FieldState> {
        let fields = self.fields.borrow();
        let editor = fields.get(&node)?.editor();
        let count = |at| editor.range_to_utf16(&(0..at)).end;
        let selection = editor.selection();
        Some(FieldState {
            text: editor.text().to_owned(),
            anchor: count(selection.anchor),
            head: count(selection.head),
            marked: editor
                .unfinished()
                .map(|range| editor.text()[range].to_owned())
                .unwrap_or_default(),
        })
    }

    /// The text fields in the order of their IDs.
    #[cfg(any(test, feature = "drawn-texts"))]
    pub fn field_states(&self) -> Vec<FieldState> {
        let mut nodes: Vec<NodeId> = self.fields.borrow().keys().copied().collect();
        nodes.sort_unstable_by_key(|node| node.0);
        nodes
            .into_iter()
            .filter_map(|node| self.field_state(node))
            .collect()
    }

    /// What the platform calls to type into the field with the focus.
    #[cfg(any(test, feature = "test-support"))]
    pub(crate) fn focused_input(
        self: &Rc<Self>,
        window: &Window,
        cx: &App,
    ) -> Option<FieldInput<Rc<Self>>> {
        let focused = Some(window.focused(cx)?);
        let fields = self.fields.borrow();
        let (id, _) = fields.iter().find(|(_, field)| field.focus == focused)?;
        Some(FieldInput {
            host: self.clone(),
            id: *id,
        })
    }

    /// The number of calls of `on_wake`.
    #[cfg(any(test, feature = "test-support"))]
    pub fn wake_count(&self) -> u32 {
        self.state.borrow().wake_count
    }

    /// The tree as a batch of commands ([`RetainedTree::to_commands`]).
    #[cfg(any(test, feature = "test-support"))]
    pub fn tree_as_batch(&self) -> Vec<u8> {
        crate::protocol::encode_commands(&self.state.borrow().tree.to_commands())
    }
}

/// What a test sees of a text field.
#[cfg(any(test, feature = "drawn-texts"))]
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FieldState {
    pub text: String,
    pub anchor: usize,
    pub head: usize,
    pub marked: String,
}

#[cfg(any(test, feature = "drawn-texts"))]
impl FieldState {
    /// 4 lines for a test in another language: the start of the selection, the cursor, the text of the
    /// IME, and the whole text. Only the last one can have a line break.
    pub fn to_lines(&self) -> String {
        let Self {
            text,
            anchor,
            head,
            marked,
        } = self;
        format!("{anchor}\n{head}\n{marked}\n{text}")
    }
}

/// A handle is not valid any more when the window closed before. Then there is nothing to do.
fn close(handles: Vec<AnyWindowHandle>, cx: &mut App) {
    for handle in handles {
        let _ = handle.update(cx, |view, window, cx| {
            let view = view.downcast::<RootView>().ok();
            // GPUI keeps the drag of a window that is gone, and then the next click in another window is lost.
            if view.is_some_and(|view| view.read(cx).dragged.is_some()) {
                cx.stop_active_drag(window);
            }
            window.remove_window();
        });
    }
}

fn set_title(handles: Vec<AnyWindowHandle>, title: &str, cx: &mut App) {
    for handle in handles {
        let _ = handle.update(cx, |_view, window, _cx| window.set_window_title(title));
    }
}

/// The root view of a window. It builds the elements from the retained tree for each frame, with no
/// call to Scala.
struct RootView {
    shim: Rc<Shim>,
    window: WindowId,
    /// The last frame had nodes that are too deep. So each problem gives one message, not one for
    /// each frame.
    too_deep: bool,
    /// The same for popups inside each other.
    too_many_layers: bool,
    /// The same for the rows of the virtual lists, for all frames.
    has_deep_rows: bool,
    handles: Handles,
    /// The value of [`State::revision`] in the last frame.
    drawn_revision: u64,
    /// The node that Scala gave the focus to while GPUI drew a question.
    focus_after_question: Option<NodeId>,
    /// The popups and menus that the window shows, the first one first.
    open_layers: Vec<OpenLayer>,
    /// [`RootView::check_layers`] runs after this frame.
    checks_layers: bool,
    /// What the last drag started with. It counts only while GPUI has a drag.
    dragged: Option<Drag>,
    /// The time since the window opened. In a test, it is the clock of the test.
    clock: Box<dyn Fn(&App) -> Duration>,
}

struct OpenLayer {
    id: NodeId,
    /// The node that had the focus when the layer opened.
    focused_before: Option<NodeId>,
}

impl RootView {
    /// The node that gets an action first: the one with the focus, or the root of the window.
    fn start_of_actions(&self, tree: &RetainedTree, window: &Window) -> Option<NodeId> {
        (self.handles.focused(window))
            .filter(|node| tree.node(*node).is_some())
            .or_else(|| tree.window(self.window).map(|window| window.root))
    }

    /// Gives the focus to a node, and scrolls it into view. While GPUI draws a question, the question
    /// needs the focus, so the node gets it after the answer.
    fn focus(&mut self, node: NodeId, window: &mut Window, cx: &mut Context<Self>) {
        if window.has_active_prompt() {
            self.focus_after_question = Some(node);
            return;
        }
        let shim = self.shim.clone();
        let handle = {
            let state = shim.state.borrow();
            // A later batch can have changed the node.
            match state.tree.node(node).and_then(Node::frame) {
                Some(frame) if frame.is_focusable() => {
                    let handle = self.handles.focus(node, frame.focusability, cx);
                    // The node can be new, and it must not miss its first event.
                    self.subscribe(&state.tree, window, cx);
                    Some(handle)
                }
                Some(_) | None => None,
            }
        };
        if let Some(handle) = handle {
            self.handles.reveal(node);
            // GPUI calls a new listener only after the deferred functions that wait now.
            window.defer(cx, move |window, cx| {
                window.focus(&handle, cx);
                // The node can have the focus already, and then GPUI draws nothing.
                window.refresh();
            });
        }
    }

    fn focus_after_question(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(node) = self.focus_after_question.take() {
            self.focus(node, window, cx);
        }
    }

    /// Compares the popups and the menus of a new frame with the ones before. GPUI knows them only after it
    /// drew the frame.
    fn check_layers_after_draw(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if !self.checks_layers {
            self.checks_layers = true;
            let view = cx.weak_entity();
            window.defer(cx, move |window, cx| {
                // The window can be gone.
                let _ = view.update(cx, |view, cx| view.check_layers(window, cx));
            });
        }
    }

    fn check_layers(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.checks_layers = false;
        let shim = self.shim.clone();
        let drawn = self.handles.layers().to_vec();
        let focused = self.handles.focused(window);
        let (open, closed): (Vec<_>, Vec<_>) =
            (self.open_layers.drain(..)).partition(|layer| drawn.contains(&layer.id));
        self.open_layers = open;
        // The focus went away with the layer. The app or a click can have moved it before.
        let back = (closed.iter())
            .filter(|_| focused.is_none())
            .filter_map(|layer| layer.focused_before)
            .find(|&node| shim.state.borrow().tree.is_focusable(node));
        let mut next = back;
        for id in drawn {
            if self.open_layers.iter().any(|layer| layer.id == id) {
                continue;
            }
            let state = shim.state.borrow();
            let is_inside = focused
                .is_some_and(|node| node == id || state.tree.ancestors(node).any(|up| up == id));
            self.open_layers.push(OpenLayer {
                id,
                focused_before: next.or(focused).filter(|_| !is_inside),
            });
            if matches!(state.tree.layer(id), Layer::Menu { .. }) && !is_inside {
                next = state.tree.menu_items(id).first().copied().or(next);
            }
        }
        if let Some(node) = next {
            self.focus(node, window, cx);
        }
    }

    /// Draws the window again in the next frame when a value of a style moves.
    fn continue_motions(&mut self, window: &Window, cx: &Context<Self>) {
        if self.handles.motions.take_moving() {
            let view = cx.entity_id();
            window.on_next_frame(move |_window, cx| cx.notify(view));
        }
    }

    fn warn_about_layers(&self) {
        crate::warn(&format!(
            "The window {} has more than {MAX_LAYERS} popups inside each other. The inner ones do not show.",
            self.window.0 as i64
        ));
    }

    fn warn_about_levels(&self) {
        crate::warn(&format!(
            "The window {} has elements with more than {MAX_DRAWN_LEVELS} levels. \
             The deeper elements do not show.",
            self.window.0 as i64
        ));
    }

    /// Builds the rows of a virtual list during the draw.
    fn rows(
        &mut self,
        list: NodeId,
        visible: &Range<usize>,
        busy: &[NodeId],
        level: usize,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> Vec<(usize, AnyElement)> {
        let shim = self.shim.clone();
        let (rows, drawn) = {
            let state = shim.state.borrow();
            let handles = &mut self.handles;
            let view = ListView {
                list,
                visible,
                busy,
                level,
                is_covered: window.has_active_prompt(),
            };
            let built = build_rows(&state.tree, &view, &shim, handles, cx);
            self.subscribe(&state.tree, window, cx);
            built
        };
        self.continue_motions(window, cx);
        if drawn.too_deep && !self.has_deep_rows {
            self.has_deep_rows = true;
            self.warn_about_levels();
        }
        if drawn.too_many_layers && !self.has_deep_rows {
            self.has_deep_rows = true;
            self.warn_about_layers();
        }
        #[cfg(any(test, feature = "drawn-texts"))]
        shim.add_drawn_texts(self.window, drawn.texts);
        rows
    }

    fn subscribe(&mut self, tree: &RetainedTree, window: &mut Window, cx: &mut Context<Self>) {
        self.handles.subscribe(tree, |node, handle| {
            vec![
                cx.on_focus(handle, window, move |view, window, cx| {
                    view.shim.emit(Event::Focus { node }, window, cx);
                }),
                cx.on_blur(handle, window, move |view, window, cx| {
                    view.shim.emit(Event::Blur { node }, window, cx);
                }),
            ]
        });
    }
}

/// Moves the focus for Tab and Shift+Tab. GPUI calls it for each key, before the nodes get the key.
///
/// It stops the event, so the nodes do not get the key, and a browser does not move its own focus out
/// of the canvas. When no node can have the focus, the event continues. It gives `false` for other keys.
fn press_tab(event: &KeystrokeEvent, window: &mut Window, cx: &mut App) -> bool {
    let modifiers = event.keystroke.modifiers;
    let is_backwards = modifiers == Modifiers::shift();
    if event.keystroke.key != "tab" || !(is_backwards || modifiers == Modifiers::none()) {
        return false;
    }
    if window.has_active_prompt() {
        // The nodes behind the question must not get the focus.
        cx.stop_propagation();
        return true;
    }
    if is_backwards {
        window.focus_prev(cx);
    } else {
        window.focus_next(cx);
    }
    if window.focused(cx).is_some() {
        cx.stop_propagation();
    }
    if let Some(Some(view)) = window.root::<RootView>() {
        view.update(cx, |view, _cx| {
            if let Some(node) = view.handles.focused(window) {
                view.handles.reveal(node);
            }
        });
    }
    true
}

/// Escape ends a drag with no drop. No other part of the app gets the key then.
fn stop_drag(event: &KeystrokeEvent, window: &mut Window, cx: &mut App) -> bool {
    let stops = event.keystroke.key == "escape" && cx.stop_active_drag(window);
    if stops {
        cx.stop_propagation();
    }
    stops
}

impl Render for RootView {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // A dialog of the platform stops the input of the window. GPUI's own question does not.
        let layer = window
            .has_active_prompt()
            .then(|| InputLayer::new(window.viewport_size()));
        let shim = self.shim.clone();
        let has_changed = shim.state.borrow().revision != self.drawn_revision;
        let (root, drawn) = {
            let state = shim.state.borrow();
            self.drawn_revision = state.revision;
            (self.handles.motions).start_frame((self.clock)(cx), cx.reduce_motion());
            if has_changed {
                self.handles.retain(&state.tree);
            }
            let built = state.tree.window(self.window).map(|window| {
                let handles = &mut self.handles;
                build_root(&state.tree, window.root, layer, &shim, handles, cx)
            });
            if has_changed {
                self.subscribe(&state.tree, window, cx);
            }
            built.unwrap_or_default()
        };
        self.continue_motions(window, cx);
        shim.check_menus(self, window, cx);
        if drawn.too_deep && !self.too_deep {
            self.warn_about_levels();
        }
        self.too_deep = drawn.too_deep;
        if drawn.too_many_layers && !self.too_many_layers {
            self.warn_about_layers();
        }
        self.too_many_layers = drawn.too_many_layers;
        if !self.open_layers.is_empty() {
            self.check_layers_after_draw(window, cx);
        }
        #[cfg(any(test, feature = "drawn-texts"))]
        {
            let mut state = shim.state.borrow_mut();
            state.drawn_texts.insert(self.window, drawn.texts);
            #[cfg(any(test, feature = "test-support"))]
            {
                *state.frames_drawn.entry(self.window).or_default() += 1;
            }
            // The images come later, when GPUI paints.
            state.drawn_images.clear();
            match self.handles.focused(window) {
                Some(node) => state.drawn_focus.insert(self.window, node),
                None => state.drawn_focus.remove(&self.window),
            };
        }
        if has_changed {
            shim.forget_gone_nodes();
        }
        root.unwrap_or_else(|| div().into_any_element())
    }
}

impl FieldHost for Rc<Shim> {
    fn with_field<A>(&self, id: NodeId, body: impl FnOnce(&mut Field) -> A) -> Option<A> {
        self.fields.borrow_mut().get_mut(&id).map(body)
    }

    fn text_changed(&self, id: NodeId, changed: Changed, cx: &mut App) {
        let Changed { revision, text } = changed;
        let event = Event::TextChanged {
            node: id,
            revision,
            text,
        };
        self.send(event, cx);
    }

    fn field_takes_key(&self, keystroke: &Keystroke, window: &Window, cx: &App) -> bool {
        let focused = window.focused(cx);
        let is_mac = cx.platform_info().is_mac();
        focused.is_some()
            && (self.fields.borrow().values())
                .find(|field| field.focus == focused)
                .is_some_and(|field| field.takes_key(keystroke, is_mac))
    }
}

impl EventSink for Rc<Shim> {
    fn emit(&self, event: Event, window: &Window, cx: &mut App) {
        match event {
            Event::MouseMove { .. } | Event::Scroll { .. } => {
                self.send_with_next_frame(event, window);
            }
            Event::Focus { .. } | Event::Blur { .. } => self.send_after_draw(event, cx),
            Event::Click { .. }
            | Event::KeyDown { .. }
            | Event::KeyUp { .. }
            | Event::MouseDown { .. }
            | Event::MouseUp { .. }
            | Event::Hover { .. }
            | Event::TextChanged { .. }
            | Event::RowsNeeded { .. }
            | Event::ActionCalled { .. }
            | Event::Dropped { .. }
            | Event::FilesDropped { .. }
            | Event::CanvasResized { .. }
            | Event::Dismissed { .. }
            | Event::WindowOpened { .. }
            | Event::WindowClosed { .. }
            | Event::WindowCloseRequested { .. }
            | Event::WindowNotOpened { .. }
            | Event::StartFailed { .. }
            | Event::CloseDelayed
            | Event::ImageFailed { .. }
            | Event::ClipboardRead { .. }
            | Event::PathsChosen { .. }
            | Event::FilesChosen { .. } => self.send(event, cx),
        }
    }

    fn rows(
        &self,
        list: NodeId,
        visible: &Range<usize>,
        level: usize,
        window: &mut Window,
        cx: &mut App,
    ) -> Vec<(usize, AnyElement)> {
        let Some(Some(view)) = window.root::<RootView>() else {
            return Vec::new();
        };
        // A field that lost the focus finishes the text of the Input Method Editor (IME) in its draw.
        let busy: Vec<NodeId> = (self.fields.borrow().iter())
            .filter(|(_, field)| field.editor().unfinished().is_some())
            .map(|(id, _)| *id)
            .chain(view.read(cx).handles.focused(window))
            // A row with an open popup stays, so the popup does not close by a scroll.
            .chain(view.read(cx).open_layers.iter().map(|layer| layer.id))
            // The copy at the mouse shows the nodes of the dragged row.
            .chain(self.dragged_node(window, cx))
            .collect();
        self.ask_for_rows(list, visible, &busy, cx);
        view.update(cx, |view, cx| {
            view.rows(list, visible, &busy, level, window, cx)
        })
    }

    fn drawing(&self, id: NodeId, size: Option<Size<gpui::Pixels>>, cx: &mut App) -> Drawing {
        if let Some(size) = size
            && (self.state.borrow_mut().canvas_sizes).insert(id, size) != Some(size)
        {
            let event = Event::CanvasResized {
                node: id,
                width: pixels(size.width),
                height: pixels(size.height),
            };
            self.request(event, cx);
        }
        let drawing = match self.state.borrow().tree.node(id) {
            Some(Node::Canvas(canvas)) => canvas.drawing.clone(),
            Some(_) | None => Drawing::default(),
        };
        #[cfg(any(test, feature = "drawn-texts"))]
        {
            let window = self.state.borrow().tree.window_of(id);
            let texts = drawing.iter().filter_map(|paint| match paint {
                Paint::Text { content, .. } => Some(content.clone()),
                Paint::Rectangle { .. } | Paint::Fill { .. } | Paint::Stroke { .. } => None,
            });
            self.add_drawn_texts(window.unwrap_or(WindowId(0)), texts);
        }
        drawing
    }

    fn with_handles<A>(
        &self,
        window: &mut Window,
        cx: &mut App,
        body: impl FnOnce(&mut Handles) -> A,
    ) -> Option<A> {
        let view = window.root::<RootView>()??;
        Some(view.update(cx, |view, _cx| body(&mut view.handles)))
    }

    fn layer_drawn(&self, id: NodeId, window: &mut Window, cx: &mut App) {
        if let Some(Some(view)) = window.root::<RootView>() {
            view.update(cx, |view, cx| {
                view.handles.layer_drawn(id);
                if !view.open_layers.iter().any(|layer| layer.id == id) {
                    view.check_layers_after_draw(window, cx);
                }
            });
        }
    }

    /// A press on the element that a popup belongs to is not outside, because a click there often closes
    /// the popup itself. A press in a popup inside this one is not outside too.
    fn pressed_outside(
        &self,
        id: NodeId,
        place: Point<gpui::Pixels>,
        window: &mut Window,
        cx: &mut App,
    ) {
        let is_outside = {
            let Some(Some(view)) = window.root::<RootView>() else {
                return;
            };
            let handles = &view.read(cx).handles;
            let has = |node: NodeId| (handles.bounds(node)).is_some_and(|at| at.contains(&place));
            let tree = &self.state.borrow().tree;
            let is_on_anchor = match tree.layer(id).placement() {
                Some(Placement::Beside { .. }) => tree.ancestors(id).next().is_some_and(has),
                Some(Placement::At { .. }) | None => false,
            };
            let is_in_inner = (handles.layers().iter())
                .any(|&inner| has(inner) && tree.ancestors(inner).any(|around| around == id));
            // An earlier event of the same press can have removed the node.
            tree.listens(id, EventKind::Dismiss) && !is_on_anchor && !is_in_inner
        };
        if is_outside {
            self.send(Event::Dismissed { node: id }, cx);
        }
    }

    fn tooltip_content(
        &self,
        id: NodeId,
        level: usize,
        window: &mut Window,
        cx: &mut App,
    ) -> Option<AnyElement> {
        let view = window.root::<RootView>()??;
        let (content, _drawn) = view.update(cx, |view, cx| {
            let state = self.state.borrow();
            let built = build_tooltip(&state.tree, id, level, self, &mut view.handles, cx);
            view.continue_motions(window, cx);
            built
        });
        #[cfg(any(test, feature = "drawn-texts"))]
        self.add_drawn_texts(view.read(cx).window, _drawn.texts);
        content
    }

    fn drag_started(
        &self,
        dragged: &Dragged,
        window: &mut Window,
        cx: &mut App,
    ) -> Size<gpui::Pixels> {
        // GPUI has the drag only after this function.
        window.defer(cx, |window, cx| {
            cx.set_active_drag_cursor_style(gpui::CursorStyle::ClosedHand, window);
        });
        let Some(Some(view)) = window.root::<RootView>() else {
            return Size::default();
        };
        // GPUI has one drag for all windows, so an earlier drag of another window is over.
        let source = view.read(cx).window;
        self.update_views(
            |open| open.id != source,
            cx,
            |view, _window, _cx| view.dragged = None,
        );
        view.update(cx, |view, _cx| {
            view.dragged = Some(Drag::Node(dragged.clone()));
            let bounds = view.handles.bounds(dragged.source);
            bounds.map(|bounds| bounds.size).unwrap_or_default()
        })
    }

    fn files_dragged(&self, files: Rc<[String]>, window: &mut Window, cx: &mut App) {
        if let Some(Some(view)) = window.root::<RootView>() {
            view.update(cx, |view, _cx| view.dragged = Some(Drag::Files(files)));
        }
    }

    fn accepts(&self, target: NodeId, dragged: &Dragged) -> bool {
        drag::accepts(&self.state.borrow().tree, target, dragged)
    }

    /// GPUI calls it for the inner element first. An element that does not accept the drag leaves it to
    /// the element around it.
    fn dropped(&self, target: NodeId, up: &gpui::MouseUpEvent, window: &mut Window, cx: &mut App) {
        let dragged = self.dragged(window, cx).filter(|dragged| match dragged {
            Drag::Node(dragged) => self.accepts(target, dragged),
            Drag::Files(_) => drag::accepts_files(&self.state.borrow().tree, target),
        });
        let bounds = (self.with_handles(window, cx, |handles| handles.bounds(target))).flatten();
        let (Some(dragged), Some(bounds)) = (dragged, bounds) else {
            return;
        };
        cx.stop_active_drag(window);
        cx.stop_propagation();
        let (place, origin) = (position(up.position), position(bounds.origin));
        let (width, height) = (pixels(bounds.size.width), pixels(bounds.size.height));
        let modifiers = modifiers(up.modifiers);
        let event = match dragged {
            Drag::Node(Dragged { source, .. }) => Event::Dropped {
                target,
                source,
                position: place,
                origin,
                width,
                height,
                modifiers,
            },
            Drag::Files(files) => Event::FilesDropped {
                target,
                files: (self.state.borrow_mut().files_to_drop.take())
                    .unwrap_or_else(|| files.iter().cloned().map(dialogs::picked).collect()),
                position: place,
                origin,
                width,
                height,
                modifiers,
            },
        };
        self.send(event, cx);
    }

    fn dragged_copy(
        &self,
        id: NodeId,
        size: Size<gpui::Pixels>,
        window: &mut Window,
        cx: &mut App,
    ) -> Option<AnyElement> {
        let view = window.root::<RootView>()??;
        // GPUI draws the copy in each window that draws during the drag.
        if self.state.borrow().tree.window_of(id) != Some(view.read(cx).window) {
            return None;
        }
        let (content, _drawn) = view.update(cx, |view, cx| {
            let state = self.state.borrow();
            let built = build_dragged_copy(&state.tree, id, size, self, &mut view.handles, cx);
            view.continue_motions(window, cx);
            built
        });
        #[cfg(any(test, feature = "drawn-texts"))]
        self.add_drawn_texts(view.read(cx).window, _drawn.texts);
        content
    }

    fn image_drawn(&self, id: ImageId, result: Result<(), &str>, cx: &mut App) {
        let mut state = self.state.borrow_mut();
        match result {
            Ok(()) => {
                #[cfg(any(test, feature = "drawn-texts"))]
                state.drawn_images.insert(id);
            }
            Err(message) => {
                // GPUI tries again in each frame, and Scala gets the problem one time.
                if state.failed_images.insert(id) {
                    let event = Event::ImageFailed {
                        id,
                        message: message.to_owned(),
                    };
                    let shim = self.clone();
                    // GPUI draws now, and Scala can change the tree.
                    cx.defer(move |cx| shim.send(event, cx));
                }
            }
        }
    }
}

#[cfg(test)]
#[path = "app_tests.rs"]
mod tests;
