package gpui4s.runtime

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}
import gpui4s.protocol.{Command, NodeId, TextRevision, TextUpdate}

/** What the window shows in each text field.
  *
  * The shim shows each change of a person at once. So the text of the last `view` is not always the text in the window,
  * and a comparison of 2 results of `view` does not find that difference.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
final private[gpui4s] case class Fields(entries: Map[NodeId, Fields.Entry]) derives Eq, Show
private[gpui4s] object Fields {

  /** @param shown    the text in the window
    * @param revision the last change of a person that the runtime knows
    */
  final case class Entry(shown: String, revision: TextRevision, answer: Answer) derives Eq, Show

  enum Answer derives Eq, Show {

    /** `view` and the window have the same text. */
    case Given

    /** A person changed the text, and the runtime did not compare it with `view` yet. */
    case Due
  }

  val empty: Fields = Fields(Map.empty)

  /** The text of a new field in the window. */
  private val Fresh: Entry = Entry("", TextRevision(0L), Answer.Given)

  extension (fields: Fields) {

    def isEmpty: Boolean = fields.entries.isEmpty

    def contains(id: NodeId): Boolean = fields.entries.contains(id)

    /** A person changed the text. */
    def typed(id: NodeId, revision: TextRevision, text: String): Fields =
      Fields(fields.entries.updated(id, Entry(text, revision, Answer.Due)))

    /** Makes the window show the text of `view`. A text that answers a change of a person keeps the earlier changes for
      * undo.
      */
    def display(id: NodeId, text: String): (Fields, List[Command]) = {
      val entry  = fields.entries.getOrElse(id, Fresh)
      val update = entry.answer match {
        case Answer.Given => TextUpdate.Replace
        case Answer.Due => TextUpdate.Correct
      }
      (
        Fields(fields.entries.updated(id, Entry(text, entry.revision, Answer.Given))),
        if (entry.shown === text) List.empty else List(Command.SetFieldText(id, entry.revision, update, text)),
      )
    }

    def remove(id: NodeId): Fields = Fields(fields.entries - id)

    /** The fields with an [[Answer.Due]]. The diff does not visit a field inside a memo with an equal dependency. */
    def due: List[NodeId] = fields.entries.collect { case (id, Entry(_, _, Answer.Due)) => id }.toList
  }

}
