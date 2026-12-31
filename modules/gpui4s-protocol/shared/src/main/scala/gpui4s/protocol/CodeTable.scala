package gpui4s.protocol

import cats.syntax.all.*
import gpui4s.core.*

/** The codes of an enum in the protocol. The encoder and the decoder use the same table.
  *
  * @param values all cases of the enum
  * @param code   the code of a case, which has 1 byte
  * @author Kevin Lee
  * @since 2026-12-29
  */
final private[protocol] case class CodeTable[A](kind: CodeKind, values: List[A], code: A => Int)
private[protocol] object CodeTable {

  extension [A](table: CodeTable[A]) {
    def write(writer: ByteWriter, a: A): Unit = writer.u8(table.code(a))

    def decoder: Decoder[A] =
      for {
        at     <- Decoder.position
        code   <- Decoder.u8
        result <- Decoder.fromEither(
                    table
                      .values
                      .find(a => table.code(a) === code)
                      .toRight(ProtocolError.UnknownCode(table.kind, code.toLong, at))
                  )
      } yield result
  }

  val nodeKind: CodeTable[NodeKind] = CodeTable(
    CodeKind.NodeKind,
    NodeKind.values.toList,
    {
      case NodeKind.Div => 0
      case NodeKind.Text => 1
      case NodeKind.Img => 2
      case NodeKind.Svg => 3
      case NodeKind.TextField => 4
      case NodeKind.VirtualList => 5
      case NodeKind.Canvas => 6
    },
  )

  val textUpdate: CodeTable[TextUpdate] = CodeTable(
    CodeKind.TextUpdate,
    TextUpdate.values.toList,
    {
      case TextUpdate.Correct => 0
      case TextUpdate.Replace => 1
    },
  )

  val windowRole: CodeTable[WindowRole] = CodeTable(
    CodeKind.WindowRole,
    WindowRole.values.toList,
    {
      case WindowRole.Main => 0
      case WindowRole.Extra => 1
    },
  )

  val pathKind: CodeTable[PathKind] = CodeTable(
    CodeKind.PathKind,
    PathKind.values.toList,
    {
      case PathKind.Files => 0
      case PathKind.Folders => 1
    },
  )

  val fileKind: CodeTable[FileKind] = CodeTable(
    CodeKind.FileKind,
    FileKind.values.toList,
    {
      case FileKind.File => 0
      case FileKind.Folder => 1
    },
  )

  val pathCount: CodeTable[PathCount] = CodeTable(
    CodeKind.PathCount,
    PathCount.values.toList,
    {
      case PathCount.One => 0
      case PathCount.Many => 1
    },
  )

  val menuMark: CodeTable[MenuMark] = CodeTable(
    CodeKind.MenuMark,
    MenuMark.values.toList,
    {
      case MenuMark.Unchecked => 0
      case MenuMark.Checked => 1
    },
  )

  val menuCommand: CodeTable[MenuCommand] = CodeTable(
    CodeKind.MenuCommand,
    MenuCommand.values.toList,
    {
      case MenuCommand.Hide => 0
      case MenuCommand.HideOthers => 1
      case MenuCommand.ShowAll => 2
      case MenuCommand.Quit => 3
      case MenuCommand.Undo => 4
      case MenuCommand.Redo => 5
      case MenuCommand.Cut => 6
      case MenuCommand.Copy => 7
      case MenuCommand.Paste => 8
      case MenuCommand.SelectAll => 9
      case MenuCommand.Minimize => 10
      case MenuCommand.Zoom => 11
      case MenuCommand.CloseWindow => 12
    },
  )

  val imageFormat: CodeTable[ImageFormat] = CodeTable(
    CodeKind.ImageFormat,
    ImageFormat.values.toList,
    {
      case ImageFormat.Png => 0
      case ImageFormat.Jpeg => 1
      case ImageFormat.Webp => 2
      case ImageFormat.Gif => 3
      case ImageFormat.Svg => 4
      case ImageFormat.Bmp => 5
      case ImageFormat.Tiff => 6
      case ImageFormat.Ico => 7
      case ImageFormat.Pnm => 8
    },
  )

  val objectFit: CodeTable[ObjectFit] = CodeTable(
    CodeKind.ObjectFit,
    ObjectFit.values.toList,
    {
      case ObjectFit.Fill => 0
      case ObjectFit.Contain => 1
      case ObjectFit.Cover => 2
      case ObjectFit.ScaleDown => 3
      case ObjectFit.None => 4
    },
  )

  val imageColors: CodeTable[ImageColors] = CodeTable(
    CodeKind.ImageColors,
    ImageColors.values.toList,
    {
      case ImageColors.Original => 0
      case ImageColors.Grayscale => 1
    },
  )

  val styleState: CodeTable[StyleState] = CodeTable(
    CodeKind.StyleState,
    StyleState.values.toList,
    {
      case StyleState.Base => 0
      case StyleState.Hover => 1
      case StyleState.Active => 2
      case StyleState.InFocus => 3
      case StyleState.Focus => 4
      case StyleState.FocusVisible => 5
      case StyleState.DragOver => 6
    },
  )

  val stylePropertyName: CodeTable[StylePropertyName] =
    CodeTable(CodeKind.StyleProperty, StylePropertyName.values.toList, _.code)

  val clickSource: CodeTable[ClickSource] = CodeTable(
    CodeKind.ClickSource,
    ClickSource.values.toList,
    {
      case ClickSource.Mouse => 0
      case ClickSource.Keyboard => 1
      case ClickSource.Touch => 2
    },
  )

  val mouseButton: CodeTable[MouseButton] = CodeTable(
    CodeKind.MouseButton,
    MouseButton.values.toList,
    {
      case MouseButton.Left => 0
      case MouseButton.Right => 1
      case MouseButton.Middle => 2
      case MouseButton.NavigateBack => 3
      case MouseButton.NavigateForward => 4
    },
  )

  /** 255 is the code for no button. */
  val pressedButton: CodeTable[Option[MouseButton]] = CodeTable(
    CodeKind.MouseButton,
    none[MouseButton] :: mouseButton.values.map(_.some),
    _.fold(255)(mouseButton.code),
  )

  val hoverEvent: CodeTable[HoverEvent] = CodeTable(
    CodeKind.HoverEvent,
    HoverEvent.values.toList,
    {
      case HoverEvent.Entered => 0
      case HoverEvent.Left => 1
    },
  )

  val keyPress: CodeTable[KeyPress] = CodeTable(
    CodeKind.KeyPress,
    KeyPress.values.toList,
    {
      case KeyPress.New => 0
      case KeyPress.Held => 1
    },
  )

  val side: CodeTable[Side] = CodeTable(
    CodeKind.Side,
    Side.values.toList,
    {
      case Side.Below => 0
      case Side.Above => 1
      case Side.Right => 2
      case Side.Left => 3
    },
  )

  val alignment: CodeTable[Alignment] = CodeTable(
    CodeKind.Alignment,
    Alignment.values.toList,
    {
      case Alignment.Start => 0
      case Alignment.Center => 1
      case Alignment.End => 2
    },
  )

  val easing: CodeTable[Easing] = CodeTable(
    CodeKind.Easing,
    Easing.values.toList,
    {
      case Easing.Linear => 0
      case Easing.EaseIn => 1
      case Easing.EaseOut => 2
      case Easing.EaseInOut => 3
    },
  )

  val repeat: CodeTable[Repeat] = CodeTable(
    CodeKind.Repeat,
    Repeat.values.toList,
    {
      case Repeat.Once => 0
      case Repeat.Loop => 1
      case Repeat.Alternate => 2
    },
  )

  val textAlign: CodeTable[TextAlign] = CodeTable(
    CodeKind.TextAlign,
    TextAlign.values.toList,
    {
      case TextAlign.Start => 0
      case TextAlign.Center => 1
      case TextAlign.End => 2
    },
  )

  val arcSize: CodeTable[ArcSize] = CodeTable(
    CodeKind.ArcSize,
    ArcSize.values.toList,
    {
      case ArcSize.Small => 0
      case ArcSize.Large => 1
    },
  )

  val arcDirection: CodeTable[ArcDirection] = CodeTable(
    CodeKind.ArcDirection,
    ArcDirection.values.toList,
    {
      case ArcDirection.Clockwise => 0
      case ArcDirection.Counterclockwise => 1
    },
  )

  val cursorStyle: CodeTable[CursorStyle] = CodeTable(
    CodeKind.CursorStyle,
    CursorStyle.values.toList,
    {
      case CursorStyle.Arrow => 0
      case CursorStyle.IBeam => 1
      case CursorStyle.Crosshair => 2
      case CursorStyle.ClosedHand => 3
      case CursorStyle.OpenHand => 4
      case CursorStyle.PointingHand => 5
      case CursorStyle.ResizeLeft => 6
      case CursorStyle.ResizeRight => 7
      case CursorStyle.ResizeLeftRight => 8
      case CursorStyle.ResizeUp => 9
      case CursorStyle.ResizeDown => 10
      case CursorStyle.ResizeUpDown => 11
      case CursorStyle.ResizeUpLeftDownRight => 12
      case CursorStyle.ResizeUpRightDownLeft => 13
      case CursorStyle.ResizeColumn => 14
      case CursorStyle.ResizeRow => 15
      case CursorStyle.IBeamCursorForVerticalLayout => 16
      case CursorStyle.OperationNotAllowed => 17
      case CursorStyle.DragLink => 18
      case CursorStyle.DragCopy => 19
      case CursorStyle.ContextualMenu => 20
    },
  )

  val overflow: CodeTable[Overflow] = CodeTable(
    CodeKind.Overflow,
    Overflow.values.toList,
    {
      case Overflow.Visible => 0
      case Overflow.Clip => 1
      case Overflow.Hidden => 2
      case Overflow.Scroll => 3
    },
  )

  val display: CodeTable[Display] = CodeTable(
    CodeKind.Display,
    Display.values.toList,
    {
      case Display.Block => 0
      case Display.Flex => 1
      case Display.None => 2
    },
  )

  val flexDirection: CodeTable[FlexDirection] = CodeTable(
    CodeKind.FlexDirection,
    FlexDirection.values.toList,
    {
      case FlexDirection.Row => 0
      case FlexDirection.Column => 1
      case FlexDirection.RowReverse => 2
      case FlexDirection.ColumnReverse => 3
    },
  )

  val flexWrap: CodeTable[FlexWrap] = CodeTable(
    CodeKind.FlexWrap,
    FlexWrap.values.toList,
    {
      case FlexWrap.NoWrap => 0
      case FlexWrap.Wrap => 1
      case FlexWrap.WrapReverse => 2
    },
  )

  val alignItems: CodeTable[AlignItems] = CodeTable(
    CodeKind.AlignItems,
    AlignItems.values.toList,
    {
      case AlignItems.Start => 0
      case AlignItems.End => 1
      case AlignItems.FlexStart => 2
      case AlignItems.FlexEnd => 3
      case AlignItems.Center => 4
      case AlignItems.Baseline => 5
      case AlignItems.Stretch => 6
    },
  )

  val alignContent: CodeTable[AlignContent] = CodeTable(
    CodeKind.AlignContent,
    AlignContent.values.toList,
    {
      case AlignContent.Start => 0
      case AlignContent.End => 1
      case AlignContent.FlexStart => 2
      case AlignContent.FlexEnd => 3
      case AlignContent.Center => 4
      case AlignContent.Stretch => 5
      case AlignContent.SpaceBetween => 6
      case AlignContent.SpaceEvenly => 7
      case AlignContent.SpaceAround => 8
    },
  )

}
