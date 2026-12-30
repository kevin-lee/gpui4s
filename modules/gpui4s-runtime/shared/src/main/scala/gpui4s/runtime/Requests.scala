package gpui4s.runtime

import gpui4s.core.ClipboardError
import gpui4s.protocol.RequestId

/** The questions to the shim that have no answer yet, with the function that makes a message from the answer.
  *
  * @param nextId the ID of the next question. An ID is never used again
  * @author Kevin Lee
  * @since 2026-12-30
  */
final private[gpui4s] case class Requests[Msg](nextId: Long, waiting: Map[RequestId, Requests.OnClipboard[Msg]])
private[gpui4s] object Requests {

  type OnClipboard[Msg] = Either[ClipboardError, Option[String]] => Msg

  def empty[Msg]: Requests[Msg] = Requests(1L, Map.empty)

  extension [Msg](requests: Requests[Msg]) {

    def add(toMsg: OnClipboard[Msg]): (Requests[Msg], RequestId) = {
      val id = RequestId(requests.nextId)
      (Requests(requests.nextId + 1L, requests.waiting.updated(id, toMsg)), id)
    }

    /** Each question gets one answer. */
    def take(id: RequestId): Option[(Requests[Msg], OnClipboard[Msg])] =
      requests.waiting.get(id).map(toMsg => (requests.copy(waiting = requests.waiting - id), toMsg))
  }

}
