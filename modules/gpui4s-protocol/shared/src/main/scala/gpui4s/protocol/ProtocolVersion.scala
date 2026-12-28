package gpui4s.protocol

/** The version of the byte layout and of the message set. `PROTOCOL_VERSION` in
  * `rust/gpui4s-shim-core/src/protocol/mod.rs` must have the same value.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ProtocolVersion {
  val Current: Int = 1
}
