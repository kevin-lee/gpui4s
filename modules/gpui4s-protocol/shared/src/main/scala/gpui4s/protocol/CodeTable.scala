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
    },
  )

  val styleState: CodeTable[StyleState] = CodeTable(
    CodeKind.StyleState,
    StyleState.values.toList,
    { case StyleState.Base => 0 },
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
