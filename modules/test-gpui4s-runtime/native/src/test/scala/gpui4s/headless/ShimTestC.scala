package gpui4s.headless

import scala.scalanative.unsafe.*

/** The test functions of the Rust shim. They exist only in the library that Cargo builds with the feature
  * `test-support` (`rust/gpui4s-shim-c/src/test_functions.rs`). They need no display.
  *
  * The functions that can call `on_event` or `on_wake` have `@blocking`, as `g4s_run` has.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
@extern
object ShimTestC {

  /** Takes the place of `g4s_run`. It returns when the window is open. */
  @name("g4s_test_start")
  @blocking
  def start(config: Ptr[Byte], len: CSize): CInt = extern

  /** Runs the app until the shim called `on_wake` `count` times since the start, for `timeoutMillis` at most. */
  @name("g4s_test_wait_for_wakes")
  @blocking
  def waitForWakes(count: CUnsignedInt, timeoutMillis: CUnsignedInt): CInt = extern

  /** The number of calls of `on_wake` since the start. */
  @name("g4s_test_wake_count")
  def wakeCount(): CUnsignedInt = extern

  /** All later functions are for this window, and it becomes the active one. */
  @name("g4s_test_select_window")
  @blocking
  def selectWindow(window: CLongLong): CInt = extern

  /** The number of open windows. */
  @name("g4s_test_window_count")
  def windowCount(): CInt = extern

  /** The window that was active last, or 0. */
  @name("g4s_test_active_window")
  def activeWindow(): CLongLong = extern

  /** The number of frames that the window drew. */
  @name("g4s_test_frames")
  def frames(window: CLongLong): CUnsignedInt = extern

  /** Clicks the center of the node. */
  @name("g4s_test_click")
  @blocking
  def click(node: CLongLong): CInt = extern

  /** Moves the mouse to the center of the node. */
  @name("g4s_test_move_over")
  @blocking
  def moveOver(node: CLongLong): CInt = extern

  @name("g4s_test_move_to")
  @blocking
  def moveTo(x: CFloat, y: CFloat): CInt = extern

  /** Moves the mouse with the left mouse button down. */
  @name("g4s_test_drag_to")
  @blocking
  def dragTo(x: CFloat, y: CFloat): CInt = extern

  @name("g4s_test_press_at")
  @blocking
  def pressAt(x: CFloat, y: CFloat): CInt = extern

  @name("g4s_test_release_at")
  @blocking
  def releaseAt(x: CFloat, y: CFloat): CInt = extern

  /** Moves the clock of the app forward, and draws the window again. */
  @name("g4s_test_advance")
  @blocking
  def advance(millis: CUnsignedInt): CInt = extern

  /** Presses the left mouse button over the node, and does not release it. */
  @name("g4s_test_press")
  @blocking
  def press(node: CLongLong): CInt = extern

  @name("g4s_test_release")
  @blocking
  def release(node: CLongLong): CInt = extern

  /** Scrolls with the mouse over the node. A negative `y` shows what is below. */
  @name("g4s_test_scroll")
  @blocking
  def scroll(node: CLongLong, y: CFloat): CInt = extern

  /** Presses a key, for example `enter` or `shift-tab`. `isHeld` is 1 when the keyboard repeats it. */
  @name("g4s_test_key_down")
  @blocking
  def keyDown(key: Ptr[Byte], len: CSize, isHeld: CInt): CInt = extern

  @name("g4s_test_key_up")
  @blocking
  def keyUp(key: Ptr[Byte], len: CSize): CInt = extern

  /** Types a text into the field with the focus, one character after the other. */
  @name("g4s_test_type_text")
  @blocking
  def typeText(text: Ptr[Byte], len: CSize): CInt = extern

  /** The Input Method Editor (IME) shows a text that is not finished. */
  @name("g4s_test_compose")
  @blocking
  def compose(text: Ptr[Byte], len: CSize): CInt = extern

  /** The IME finishes its text. */
  @name("g4s_test_commit")
  @blocking
  def commit(text: Ptr[Byte], len: CSize): CInt = extern

  /** 4 lines: the start of the selection, the cursor, the unfinished text of the IME, and the whole text. */
  @name("g4s_test_field")
  def field(node: CLongLong, buffer: Ptr[Byte], capacity: CSize): CSize = extern

  /** The text in the clipboard of the test platform. */
  @name("g4s_test_clipboard")
  def clipboard(buffer: Ptr[Byte], capacity: CSize): CSize = extern

  @name("g4s_test_set_clipboard")
  def setClipboard(text: Ptr[Byte], len: CSize): CInt = extern

  /** The node that had the focus in the last frame, or 0. */
  @name("g4s_test_focus")
  def focus(): CLongLong = extern

  /** The waiting mouse moves and scroll events go to Scala, as before each frame of a real window. */
  @name("g4s_test_next_frame")
  @blocking
  def nextFrame(): CInt = extern

  /** Writes x, y, width and height. */
  @name("g4s_test_bounds")
  def bounds(node: CLongLong, out: Ptr[CFloat]): CInt = extern

  /** Drags files from another app to a place. `paths` has one path on each line. */
  @name("g4s_test_drag_files")
  @blocking
  def dragFiles(paths: Ptr[Byte], len: CSize, x: CFloat, y: CFloat): CInt = extern

  @name("g4s_test_drop_files")
  @blocking
  def dropFiles(x: CFloat, y: CFloat): CInt = extern

  /** The file dialog that waits: 0 none, 1 one that opens files or folders, 2 one for a new file. */
  @name("g4s_test_dialog")
  def dialog(): CInt = extern

  /** Selects the paths in the file dialog, one on each line. With no path, it cancels the dialog. */
  @name("g4s_test_answer_dialog")
  @blocking
  def answerDialog(paths: Ptr[Byte], len: CSize): CInt = extern

  /** The items of the menus, one on each line. */
  @name("g4s_test_menus")
  def menus(buffer: Ptr[Byte], capacity: CSize): CSize = extern

  /** Clicks a menu item, for example `File > Save`. It gives an error for a gray item. */
  @name("g4s_test_click_menu")
  @blocking
  def clickMenu(path: Ptr[Byte], len: CSize): CInt = extern

  /** Presses a key as macOS does: the menus get it when the window does not use it. It gives 1 when an item had it. */
  @name("g4s_test_key_with_menus")
  @blocking
  def keyWithMenus(key: Ptr[Byte], len: CSize): CInt = extern

  /** Clicks the close button. It gives an error when the window stays open. */
  @name("g4s_test_close_window")
  @blocking
  def closeWindow(): CInt = extern

  /** The message of the open question. It is empty when no question is open. */
  @name("g4s_test_question")
  def question(buffer: Ptr[Byte], capacity: CSize): CSize = extern

  /** Selects the button with this label in the question. */
  @name("g4s_test_answer")
  @blocking
  def answer(label: Ptr[Byte], len: CSize): CInt = extern

  /** Does what AppKit does for a quit from the Dock. It gives an error when the shim wants to answer later. */
  @name("g4s_test_dock_quit")
  @blocking
  def dockQuit(): CInt = extern

  /** Does what GPUI does before the process ends. */
  @name("g4s_test_quit")
  @blocking
  def quit(): CInt = extern

  @name("g4s_test_has_ended")
  def hasEnded(): CInt = extern

  @name("g4s_test_drawn_texts")
  def drawnTexts(buffer: Ptr[Byte], capacity: CSize): CSize = extern

  /** The IDs of the images that the last frame drew, with a line feed between them. */
  @name("g4s_test_drawn_images")
  def drawnImages(buffer: Ptr[Byte], capacity: CSize): CSize = extern

  /** 1 when GPUI has the decoded pixels of the image. */
  @name("g4s_test_has_image")
  def hasImage(image: CLongLong): CInt = extern

  @name("g4s_test_title")
  def title(buffer: Ptr[Byte], capacity: CSize): CSize = extern

  /** The retained tree as a batch of commands. `ReferenceTree.toCommands` gives the same commands. */
  @name("g4s_test_tree")
  def tree(buffer: Ptr[Byte], capacity: CSize): CSize = extern

  @name("g4s_test_end")
  @blocking
  def end(): CInt = extern

  @name("g4s_test_panic")
  def panic(): CInt = extern

}

/** Functions of the C library of macOS that the tests use. */
@extern
object MacOsC {

  /** Returns 1 when the calling thread is the main thread of the process. */
  @name("pthread_main_np")
  def isMainThread(): CInt = extern

}
