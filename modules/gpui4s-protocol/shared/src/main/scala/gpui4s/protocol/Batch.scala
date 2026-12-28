package gpui4s.protocol

import cats.derived.*
import cats.{Eq, Show}

/** The result of a decoder.
  *
  * @param messages the messages that the decoder knows, in the order of the batch
  * @param skipped  the operation codes of the messages that the decoder does not know, in the order of the batch
  * @author Kevin Lee
  * @since 2026-12-29
  */
final case class Batch[A](messages: List[A], skipped: List[Int]) derives Eq, Show
