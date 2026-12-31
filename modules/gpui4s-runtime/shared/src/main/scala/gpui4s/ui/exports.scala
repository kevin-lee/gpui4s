package gpui4s.ui

/* The names that most apps need: `import gpui4s.ui.*` and nothing else. The other public types are in `gpui4s.core`.
 * It is a list, because Scala does not allow a wildcard export of a package. `UiImportSpec` uses each name.
 */

export gpui4s.core.{button, div, img, memo, px, rems, svg, text, textField, virtualList}
export gpui4s.core.{menu, menuItem, popup, tooltip, Placement, Position}
export gpui4s.core.{ms, Easing, Millis, Repeat}
export gpui4s.core.{Bounds, DragType, DropEvent}
export gpui4s.core.{canvas, ArcDirection, ArcSize, CanvasSize, Paint, Path}
export gpui4s.core.{AppWindow, ClipboardError, CloseQuestion, Cmd, Program, Sub, WindowOptions}
export gpui4s.core.{ClickEvent, Color, CursorStyle, Fraction, Key, Opacity, Pixels, Rems, Style}
export gpui4s.core.{HoverEvent, MouseButton, MouseDownEvent, MouseMoveEvent, MouseUpEvent, ScrollDelta, ScrollEvent}
export gpui4s.core.{ImageBytes, ImageFormat, ImageSource, ObjectFit}
export gpui4s.core.{mb, ByteCount, FileContent, FileKind, PickedFile}
export gpui4s.core.{FileDialogError, FilePath, FileReadError, FileSaveError, OpenOptions, SaveOptions, SaveResult}
export gpui4s.core.{Menu, MenuCommand, MenuItem, MenuMark}
export gpui4s.core.{Action, KeyBinding, Shortcut, ShortcutKey}
export gpui4s.core.{FocusHandle, KeyDownEvent, KeyName, KeyPress, KeyUpEvent, Keystroke, ModifierKey}

/* `Element` is not an `export`, because an `export` makes a `def Element`. For the type `Element.Div[Msg]`, Scala 3.3 then
 * finds each extension method 2 times: in `gpui4s.ui.Element` and in `gpui4s.core.Element`. It follows a `val` to the
 * original object. Scala 3.9.0 does not have this problem, so put `Element` back into the list above with that version.
 */
type Element[+Msg] = gpui4s.core.Element[Msg]
val Element: gpui4s.core.Element.type = gpui4s.core.Element
