//! The opposite directions of the codecs, which only the tests need: the encoder for commands and
//! the decoder for events. In an app, Scala has them.

use super::codec::{Batch, COMMAND_MAGIC, EVENT_MAGIC, decode, encode};
use super::command::{
    Command, Focusability, KeyBinding, Shortcut, WindowSize, code as command_code, focusability,
};
use super::dialog::{MIN_FILE_BYTES, read_files_result, read_paths_result};
use super::error::{CodeKind, ProtocolError};
use super::event::{
    ClickSource, ClipboardResult, Event, HoverEvent, KeyPress, Keystroke, Modifiers, MouseButton,
    NO_BUTTON, Position, ScrollDelta, StartFailure, clipboard_result, code as event_code, key_char,
    scroll_unit, start_failure,
};
use super::image::{ImageSource, ImageStyle, image_source};
use super::number::{
    ClickCount, ImageId, Lines, NodeId, Pixels, RequestId, RowCount, RowIndex, TextRevision,
    WindowId,
};
use super::reader::{Read, Reader, Result};
use super::style::{AbsoluteLength, Color, DefiniteLength, Length};
use super::writer::{Write, Writer};

impl Write for WindowSize {
    fn write(&self, writer: &mut Writer) {
        self.width.write(writer);
        self.height.write(writer);
    }
}

pub fn encode_commands(commands: &[Command]) -> Vec<u8> {
    encode(COMMAND_MAGIC, commands, write_command)
}

pub fn decode_events(bytes: &[u8]) -> Result<Batch<Event>> {
    decode(bytes, EVENT_MAGIC, read_event)
}

impl Write for Color {
    fn write(&self, writer: &mut Writer) {
        for channel in [self.red, self.green, self.blue, self.alpha] {
            writer.u8(channel);
        }
    }
}

impl Write for AbsoluteLength {
    fn write(&self, writer: &mut Writer) {
        match self {
            AbsoluteLength::InPixels(pixels) => {
                writer.u8(0);
                pixels.write(writer);
            }
            AbsoluteLength::InRems(rems) => {
                writer.u8(1);
                rems.write(writer);
            }
        }
    }
}

impl Write for DefiniteLength {
    fn write(&self, writer: &mut Writer) {
        match self {
            DefiniteLength::Absolute(length) => length.write(writer),
            DefiniteLength::Relative(fraction) => {
                writer.u8(2);
                fraction.write(writer);
            }
        }
    }
}

impl Write for Length {
    fn write(&self, writer: &mut Writer) {
        match self {
            Length::Definite(length) => length.write(writer),
            Length::Auto => writer.u8(3),
        }
    }
}

impl Write for Focusability {
    fn write(&self, writer: &mut Writer) {
        match self {
            Focusability::NotFocusable => writer.u8(focusability::NOT_FOCUSABLE),
            Focusability::Focusable => writer.u8(focusability::FOCUSABLE),
            Focusability::TabStop { index } => {
                writer.u8(focusability::TAB_STOP);
                writer.i32(*index);
            }
        }
    }
}

impl Write for KeyBinding {
    fn write(&self, writer: &mut Writer) {
        let Shortcut {
            key,
            modifiers,
            secondary,
        } = &self.shortcut;
        let secondary = if *secondary { Shortcut::SECONDARY } else { 0 };
        writer.string(key);
        writer.u8(modifiers.mask() | secondary);
        writer.string(&self.action);
    }
}

impl Write for ImageStyle {
    fn write(&self, writer: &mut Writer) {
        self.object_fit.write(writer);
        self.colors.write(writer);
    }
}

impl Write for ImageSource {
    fn write(&self, writer: &mut Writer) {
        match self {
            ImageSource::Bytes { format, bytes } => {
                writer.u8(image_source::BYTES);
                format.write(writer);
                writer.section(bytes);
            }
            ImageSource::Uri { uri } => {
                writer.u8(image_source::URI);
                writer.string(uri);
            }
        }
    }
}

fn write_command(command: &Command, writer: &mut Writer) {
    match command {
        Command::CreateNode { id, kind } => writer.message(command_code::CREATE_NODE, |payload| {
            id.write(payload);
            kind.write(payload);
        }),
        Command::RemoveNode { id } => {
            writer.message(command_code::REMOVE_NODE, |payload| id.write(payload));
        }
        Command::InsertChild {
            parent,
            index,
            child,
        } => writer.message(command_code::INSERT_CHILD, |payload| {
            parent.write(payload);
            index.write(payload);
            child.write(payload);
        }),
        Command::MoveChild { parent, from, to } => {
            writer.message(command_code::MOVE_CHILD, |payload| {
                parent.write(payload);
                from.write(payload);
                to.write(payload);
            });
        }
        Command::RemoveChild { parent, child } => {
            writer.message(command_code::REMOVE_CHILD, |payload| {
                parent.write(payload);
                child.write(payload);
            });
        }
        Command::SetText { id, text } => writer.message(command_code::SET_TEXT, |payload| {
            id.write(payload);
            payload.string(text);
        }),
        Command::SetStyle {
            id,
            state,
            properties,
        } => writer.message(command_code::SET_STYLE, |payload| {
            id.write(payload);
            state.write(payload);
            payload.list(properties);
        }),
        Command::ClearStyle {
            id,
            state,
            properties,
        } => writer.message(command_code::CLEAR_STYLE, |payload| {
            id.write(payload);
            state.write(payload);
            payload.list(properties);
        }),
        Command::SetListeners { id, events } => {
            writer.message(command_code::SET_LISTENERS, |payload| {
                id.write(payload);
                payload.u32(events.mask());
            });
        }
        Command::SetFocusability { id, focusability } => {
            writer.message(command_code::SET_FOCUSABILITY, |payload| {
                id.write(payload);
                focusability.write(payload);
            });
        }
        Command::FocusNode { id } => {
            writer.message(command_code::FOCUS_NODE, |payload| id.write(payload));
        }
        Command::SetImage { id, image } => {
            writer.message(command_code::SET_IMAGE, |payload| {
                id.write(payload);
                image.write(payload);
            });
        }
        Command::SetImageStyle { id, style } => {
            writer.message(command_code::SET_IMAGE_STYLE, |payload| {
                id.write(payload);
                style.write(payload);
            });
        }
        Command::SetFieldText {
            id,
            revision,
            update,
            text,
        } => writer.message(command_code::SET_FIELD_TEXT, |payload| {
            id.write(payload);
            revision.write(payload);
            update.write(payload);
            payload.string(text);
        }),
        Command::SetPlaceholder { id, text } => {
            writer.message(command_code::SET_PLACEHOLDER, |payload| {
                id.write(payload);
                payload.string(text);
            });
        }
        Command::SetRows {
            id,
            count,
            height,
            indexes,
        } => writer.message(command_code::SET_ROWS, |payload| {
            id.write(payload);
            count.write(payload);
            height.write(payload);
            payload.list(indexes);
        }),
        Command::SetActions { id, actions } => {
            writer.message(command_code::SET_ACTIONS, |payload| {
                id.write(payload);
                payload.list(actions);
            });
        }
        Command::SetLayer { id, layer } => writer.message(command_code::SET_LAYER, |payload| {
            id.write(payload);
            layer.write(payload);
        }),
        Command::SetTransition { id, transition } => {
            writer.message(command_code::SET_TRANSITION, |payload| {
                id.write(payload);
                transition.write(payload);
            });
        }
        Command::SetAnimation { id, animation } => {
            writer.message(command_code::SET_ANIMATION, |payload| {
                id.write(payload);
                animation.write(payload);
            });
        }
        Command::SetDragDrop { id, drag, drops } => {
            writer.message(command_code::SET_DRAG_DROP, |payload| {
                id.write(payload);
                drag.write(payload);
                payload.list(drops);
            });
        }
        Command::SetDrawing { id, paints } => {
            writer.message(command_code::SET_DRAWING, |payload| {
                id.write(payload);
                payload.list(paints);
            });
        }
        Command::OpenWindow {
            id,
            role,
            options,
            root_node,
        } => writer.message(command_code::OPEN_WINDOW, |payload| {
            id.write(payload);
            role.write(payload);
            payload.string(&options.title);
            options.width.write(payload);
            options.height.write(payload);
            options.minimum.write(payload);
            root_node.write(payload);
        }),
        Command::CloseWindow { id } => {
            writer.message(command_code::CLOSE_WINDOW, |payload| id.write(payload));
        }
        Command::SetWindowTitle { id, title } => {
            writer.message(command_code::SET_WINDOW_TITLE, |payload| {
                id.write(payload);
                payload.string(title);
            });
        }
        Command::BringWindowToFront { id } => {
            writer.message(command_code::BRING_WINDOW_TO_FRONT, |payload| {
                id.write(payload);
            });
        }
        Command::Quit => writer.message(command_code::QUIT, |_payload| ()),
        Command::SetCloseQuestion { question } => {
            writer.message(command_code::SET_CLOSE_QUESTION, |payload| {
                payload.string(&question.message);
                payload.string(&question.detail);
                payload.string(&question.wait_label);
                payload.string(&question.quit_label);
            });
        }
        Command::ClearCloseQuestion => {
            writer.message(command_code::CLEAR_CLOSE_QUESTION, |_payload| ());
        }
        Command::AskBeforeQuit => writer.message(command_code::ASK_BEFORE_QUIT, |_payload| ()),
        Command::AddImage { id, source } => writer.message(command_code::ADD_IMAGE, |payload| {
            id.write(payload);
            source.write(payload);
        }),
        Command::RemoveImage { id } => {
            writer.message(command_code::REMOVE_IMAGE, |payload| id.write(payload));
        }
        Command::WriteClipboard { text } => {
            writer.message(command_code::WRITE_CLIPBOARD, |payload| {
                payload.string(text)
            });
        }
        Command::ReadClipboard { request } => {
            writer.message(command_code::READ_CLIPBOARD, |payload| {
                request.write(payload)
            });
        }
        Command::SetKeyBindings { bindings } => {
            writer.message(command_code::SET_KEY_BINDINGS, |payload| {
                payload.list(bindings)
            });
        }
        Command::SetMenus { menus } => {
            writer.message(command_code::SET_MENUS, |payload| payload.list(menus));
        }
        Command::ChoosePaths {
            request,
            kind,
            options,
        } => writer.message(command_code::CHOOSE_PATHS, |payload| {
            request.write(payload);
            kind.write(payload);
            options.write(payload);
        }),
        Command::ChooseSavePath { request, options } => {
            writer.message(command_code::CHOOSE_SAVE_PATH, |payload| {
                request.write(payload);
                options.write(payload);
            });
        }
    }
}

fn read_modifiers(reader: &mut Reader<'_>) -> Result<Modifiers> {
    let position = reader.position();
    let mask = reader.u8()?;
    match mask & !Modifiers::KNOWN {
        0 => Ok(Modifiers::from_mask(mask)),
        unknown => Err(ProtocolError::UnknownCode {
            kind: CodeKind::Modifiers,
            code: u32::from(unknown),
            position,
        }),
    }
}

impl Read for Keystroke {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let key = reader.string()?;
        let position = reader.position();
        let key_char = match reader.u8()? {
            key_char::ABSENT => None,
            key_char::PRESENT => Some(reader.string()?),
            code => {
                return Err(ProtocolError::UnknownCode {
                    kind: CodeKind::KeyChar,
                    code: u32::from(code),
                    position,
                });
            }
        };
        Ok(Keystroke {
            key,
            key_char,
            modifiers: read_modifiers(reader)?,
        })
    }
}

fn read_pressed(reader: &mut Reader<'_>) -> Result<Option<MouseButton>> {
    reader.code(CodeKind::MouseButton, |code| match code {
        NO_BUTTON => Some(None),
        _ => MouseButton::from_code(code).map(Some),
    })
}

fn read_scroll_delta(reader: &mut Reader<'_>) -> Result<ScrollDelta> {
    let position = reader.position();
    match reader.u8()? {
        scroll_unit::PIXELS => Ok(ScrollDelta::InPixels {
            x: Pixels::read(reader)?,
            y: Pixels::read(reader)?,
        }),
        scroll_unit::LINES => Ok(ScrollDelta::InLines {
            x: Lines::read(reader)?,
            y: Lines::read(reader)?,
        }),
        code => Err(ProtocolError::UnknownCode {
            kind: CodeKind::ScrollUnit,
            code: u32::from(code),
            position,
        }),
    }
}

fn read_start_failure(reader: &mut Reader<'_>) -> Result<StartFailure> {
    let position = reader.position();
    match reader.u8()? {
        start_failure::WINDOW_NOT_OPENED => Ok(StartFailure::WindowNotOpened {
            id: WindowId::read(reader)?,
            message: reader.string()?,
        }),
        start_failure::FONT_NOT_LOADED => Ok(StartFailure::FontNotLoaded {
            message: reader.string()?,
        }),
        code => Err(ProtocolError::UnknownCode {
            kind: CodeKind::StartFailure,
            code: u32::from(code),
            position,
        }),
    }
}

fn read_clipboard_result(reader: &mut Reader<'_>) -> Result<ClipboardResult> {
    let position = reader.position();
    match reader.u8()? {
        clipboard_result::NO_TEXT => Ok(ClipboardResult::NoText),
        clipboard_result::TEXT => Ok(ClipboardResult::Text {
            text: reader.string()?,
        }),
        clipboard_result::UNAVAILABLE => Ok(ClipboardResult::Unavailable),
        clipboard_result::DENIED => Ok(ClipboardResult::Denied {
            message: reader.string()?,
        }),
        code => Err(ProtocolError::UnknownCode {
            kind: CodeKind::ClipboardResult,
            code: u32::from(code),
            position,
        }),
    }
}

fn read_event(code: u16, reader: &mut Reader<'_>) -> Result<Option<Event>> {
    let event = match code {
        event_code::CLICK => Event::Click {
            node: NodeId::read(reader)?,
            source: ClickSource::read(reader)?,
            position: Position::read(reader)?,
            modifiers: read_modifiers(reader)?,
            count: ClickCount::read(reader)?,
        },
        event_code::MOUSE_DOWN => Event::MouseDown {
            node: NodeId::read(reader)?,
            button: MouseButton::read(reader)?,
            position: Position::read(reader)?,
            modifiers: read_modifiers(reader)?,
            count: ClickCount::read(reader)?,
        },
        event_code::MOUSE_UP => Event::MouseUp {
            node: NodeId::read(reader)?,
            button: MouseButton::read(reader)?,
            position: Position::read(reader)?,
            modifiers: read_modifiers(reader)?,
            count: ClickCount::read(reader)?,
        },
        event_code::MOUSE_MOVE => Event::MouseMove {
            node: NodeId::read(reader)?,
            position: Position::read(reader)?,
            pressed: read_pressed(reader)?,
            modifiers: read_modifiers(reader)?,
        },
        event_code::HOVER => Event::Hover {
            node: NodeId::read(reader)?,
            event: HoverEvent::read(reader)?,
        },
        event_code::SCROLL => Event::Scroll {
            node: NodeId::read(reader)?,
            position: Position::read(reader)?,
            delta: read_scroll_delta(reader)?,
            modifiers: read_modifiers(reader)?,
        },
        event_code::KEY_DOWN => Event::KeyDown {
            node: NodeId::read(reader)?,
            keystroke: Keystroke::read(reader)?,
            press: KeyPress::read(reader)?,
        },
        event_code::KEY_UP => Event::KeyUp {
            node: NodeId::read(reader)?,
            keystroke: Keystroke::read(reader)?,
        },
        event_code::FOCUS => Event::Focus {
            node: NodeId::read(reader)?,
        },
        event_code::BLUR => Event::Blur {
            node: NodeId::read(reader)?,
        },
        event_code::TEXT_CHANGED => Event::TextChanged {
            node: NodeId::read(reader)?,
            revision: TextRevision::read(reader)?,
            text: reader.string()?,
        },
        event_code::ROWS_NEEDED => Event::RowsNeeded {
            node: NodeId::read(reader)?,
            first: RowIndex::read(reader)?,
            count: RowCount::read(reader)?,
            keep: reader.list(8)?,
        },
        event_code::ACTION_CALLED => Event::ActionCalled {
            node: NodeId::read(reader)?,
            action: reader.string()?,
        },
        event_code::DISMISSED => Event::Dismissed {
            node: NodeId::read(reader)?,
        },
        event_code::DROPPED => Event::Dropped {
            target: NodeId::read(reader)?,
            source: NodeId::read(reader)?,
            position: Position::read(reader)?,
            origin: Position::read(reader)?,
            width: Pixels::read(reader)?,
            height: Pixels::read(reader)?,
            modifiers: read_modifiers(reader)?,
        },
        event_code::FILES_DROPPED => Event::FilesDropped {
            target: NodeId::read(reader)?,
            files: reader.list(MIN_FILE_BYTES)?,
            position: Position::read(reader)?,
            origin: Position::read(reader)?,
            width: Pixels::read(reader)?,
            height: Pixels::read(reader)?,
            modifiers: read_modifiers(reader)?,
        },
        event_code::CANVAS_RESIZED => Event::CanvasResized {
            node: NodeId::read(reader)?,
            width: Pixels::read(reader)?,
            height: Pixels::read(reader)?,
        },
        event_code::WINDOW_OPENED => Event::WindowOpened {
            id: WindowId::read(reader)?,
        },
        event_code::WINDOW_CLOSED => Event::WindowClosed {
            id: WindowId::read(reader)?,
        },
        event_code::WINDOW_CLOSE_REQUESTED => Event::WindowCloseRequested {
            id: WindowId::read(reader)?,
        },
        event_code::WINDOW_NOT_OPENED => Event::WindowNotOpened {
            id: WindowId::read(reader)?,
            message: reader.string()?,
        },
        event_code::START_FAILED => Event::StartFailed {
            failure: read_start_failure(reader)?,
        },
        event_code::CLOSE_DELAYED => Event::CloseDelayed,
        event_code::IMAGE_FAILED => Event::ImageFailed {
            id: ImageId::read(reader)?,
            message: reader.string()?,
        },
        event_code::CLIPBOARD_READ => Event::ClipboardRead {
            request: RequestId::read(reader)?,
            result: read_clipboard_result(reader)?,
        },
        event_code::PATHS_CHOSEN => Event::PathsChosen {
            request: RequestId::read(reader)?,
            result: read_paths_result(reader)?,
        },
        event_code::FILES_CHOSEN => Event::FilesChosen {
            request: RequestId::read(reader)?,
            result: read_files_result(reader)?,
        },
        _ => return Ok(None),
    };
    Ok(Some(event))
}
