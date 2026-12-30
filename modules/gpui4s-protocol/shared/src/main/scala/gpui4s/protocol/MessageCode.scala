package gpui4s.protocol

/** The operation codes of the commands, in the order of the cases of [[Command]].
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[protocol] enum CommandCode(val code: Int) {
  case CreateNode extends CommandCode(0x0001)
  case RemoveNode extends CommandCode(0x0002)
  case InsertChild extends CommandCode(0x0003)
  case MoveChild extends CommandCode(0x0004)
  case RemoveChild extends CommandCode(0x0005)
  case SetText extends CommandCode(0x0010)
  case SetStyle extends CommandCode(0x0011)
  case ClearStyle extends CommandCode(0x0012)
  case SetListeners extends CommandCode(0x0013)
  case SetFocusability extends CommandCode(0x0014)
  case FocusNode extends CommandCode(0x0015)
  case SetImage extends CommandCode(0x0016)
  case SetImageStyle extends CommandCode(0x0017)
  case SetFieldText extends CommandCode(0x0018)
  case SetPlaceholder extends CommandCode(0x0019)
  case SetRows extends CommandCode(0x001a)
  case SetActions extends CommandCode(0x001b)
  case SetLayer extends CommandCode(0x001c)
  case SetTransition extends CommandCode(0x001d)
  case SetAnimation extends CommandCode(0x001e)
  case SetDragDrop extends CommandCode(0x001f)
  case OpenWindow extends CommandCode(0x0020)
  case CloseWindow extends CommandCode(0x0021)
  case SetWindowTitle extends CommandCode(0x0022)
  case Quit extends CommandCode(0x0030)
  case SetCloseQuestion extends CommandCode(0x0031)
  case ClearCloseQuestion extends CommandCode(0x0032)
  case AskBeforeQuit extends CommandCode(0x0033)
  case AddImage extends CommandCode(0x0040)
  case RemoveImage extends CommandCode(0x0041)
  case WriteClipboard extends CommandCode(0x0050)
  case ReadClipboard extends CommandCode(0x0051)
  case SetKeyBindings extends CommandCode(0x0060)
  case SetDrawing extends CommandCode(0x0070)
}

/** The operation codes of the events, in the order of the cases of [[Event]]. */
private[protocol] enum EventCode(val code: Int) {
  case Click extends EventCode(0x0001)
  case MouseDown extends EventCode(0x0002)
  case MouseUp extends EventCode(0x0003)
  case MouseMove extends EventCode(0x0004)
  case Hover extends EventCode(0x0005)
  case Scroll extends EventCode(0x0006)
  case KeyDown extends EventCode(0x0007)
  case KeyUp extends EventCode(0x0008)
  case Focus extends EventCode(0x0009)
  case Blur extends EventCode(0x000a)
  case TextChanged extends EventCode(0x000b)
  case RowsNeeded extends EventCode(0x000c)
  case ActionCalled extends EventCode(0x000d)
  case Dismissed extends EventCode(0x000e)
  case Dropped extends EventCode(0x000f)
  case CanvasResized extends EventCode(0x0010)
  case WindowOpened extends EventCode(0x0020)
  case WindowClosed extends EventCode(0x0021)
  case StartFailed extends EventCode(0x0030)
  case CloseDelayed extends EventCode(0x0031)
  case ImageFailed extends EventCode(0x0040)
  case ClipboardRead extends EventCode(0x0050)
}
