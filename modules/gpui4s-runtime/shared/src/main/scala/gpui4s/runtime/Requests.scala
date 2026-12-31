package gpui4s.runtime

import gpui4s.core.{ClipboardError, Cmd, FileContent, FileDialogError, FilePath, FileSaveError, PickedFile, SaveResult}
import gpui4s.protocol.RequestId

/** The questions to the shim that have no answer yet, with the function that makes a message from the answer.
  *
  * @param nextId the ID of the next question. An ID is never used again
  * @author Kevin Lee
  * @since 2026-12-30
  */
final private[gpui4s] case class Requests[Msg](nextId: Long, waiting: Map[RequestId, Requests.Question[Msg]])
private[gpui4s] object Requests {

  enum Question[Msg] {
    case Clipboard(toMsg: Either[ClipboardError, Option[String]] => Msg)

    /** The dialog for files. */
    case Files(toMsg: Either[FileDialogError, Option[List[PickedFile]]] => Msg)

    /** The dialog for folders, and the one that gives only the path of a new file. */
    case Paths(toMsg: Either[FileDialogError, Option[List[FilePath]]] => Msg)

    /** The dialog for the place of this content. */
    case Save(content: FileContent, toMsg: Either[FileSaveError, SaveResult] => Msg, onClose: Cmd.OnClose)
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
