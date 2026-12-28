package gpui4s.protocol

import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object ProtocolErrorSpec extends Properties {

  override def tests: List[Test] = List(
    example("each error says what is wrong and where", testMessages)
  )

  def testMessages: Result =
    Result.all(
      List(
        ProtocolError.WrongMagic(5L).message ==== "The batch starts with the wrong magic bytes: 5",
        ProtocolError.WrongVersion(2L).message ====
          "The batch has the protocol version 2, but this side has 1",
        ProtocolError.CutOff(8, 7, 18).message ==== "The value at byte 18 needs 8 bytes, but 7 remain",
        ProtocolError.LengthTooLarge(9L, 1, 26).message ====
          "The length 9 at byte 26 is too large, because 1 bytes remain",
        ProtocolError.TrailingBytes(2, 18).message ==== "2 bytes remain at byte 18, after the last value",
        ProtocolError.InvalidUtf8(30).message ==== "The string at byte 30 is not valid UTF-8",
        ProtocolError.UnknownCode(CodeKind.NodeKind, 9L, 26).message ====
          "NodeKind has the unknown code 9 at byte 26",
        ProtocolError.NumberOutOfRange(NumberKind.Pixels, 33).message ====
          "Pixels has a number that is not in its range at byte 33",
      )
    )

}
