package gpui4s.protocol

import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object StylePropertySpec extends Properties {

  override def tests: List[Test] = List(
    property("the name of a property has the code that the codec writes", testName)
  )

  /** The bytes before the property: the header (12), the operation code and the length (6), the node id (8),
    * the state (1) and the count (4).
    */
  private val PropertyStart: Int = 31

  def testName: Property =
    for {
      property <- ProtocolGens.genStyleProperty.log("property")
    } yield {
      val bytes = CommandCodec.encode(List(Command.SetStyle(NodeId(1L), StyleState.Base, List(property))))
      bytes.lift(PropertyStart).map(_.toInt) ==== Some(property.name.code)
    }

}
