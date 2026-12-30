package gpui4s.runtime

import gpui4s.core.{ClipboardError, FileDialogError, FilePath}
import gpui4s.protocol.RequestId

/** The questions to the shim that have no answer yet, with the function that makes a message from the answer.
  *
  * @param nextId the ID of the next question. An ID is never used again
  * @author Kevin Lee
  * @since 2026-12-30
  */
final private[gpui4s] case class Requests[Msg](nextId: Long, waiting: Map[RequestId, Requests.Question[Msg]])
private[gpui4s] object Requests {

  type OnPaths[Msg] = Either[FileDialogError, Option[List[FilePath]]] => Msg

  enum Question[Msg] {
    case Clipboard(toMsg: Either[ClipboardError, Option[String]] => Msg)

    /** A file dialog. */
    case Paths(toMsg: OnPaths[Msg])
  }

  def empty[Msg]: Requests[Msg] = Requests(1L, Map.empty)

  extension [Msg](requests: Requests[Msg]) {

    def add(question: Question[Msg]): (Requests[Msg], RequestId) = {
      val id = RequestId(requests.nextId)
      (Requests(requests.nextId + 1L, requests.waiting.updated(id, question)), id)
    }

    /** Each question gets one answer. `select` gives `None` when the answer belongs to a different kind of question. */
    def take[A](id: RequestId)(select: Question[Msg] => Option[A]): Option[(Requests[Msg], A)] =
      requests.waiting.get(id).flatMap(select).map(a => (requests.copy(waiting = requests.waiting - id), a))
  }

}
