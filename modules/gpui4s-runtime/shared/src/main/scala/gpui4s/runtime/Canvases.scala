package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.{CanvasSize, Paint}
import gpui4s.protocol.{Command, NodeId}

/** The canvases that the backend has.
  *
  * A drawing needs the size of its canvas, and the backend tells the size only when it draws. So a new canvas has no
  * drawing, and the answer to the first request of the backend gives it one.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
final private[gpui4s] case class Canvases(entries: Map[NodeId, Canvases.Entry])
private[gpui4s] object Canvases {

  /** @param draw  the function of the last `view`
    * @param size  is `None` until the first request of the backend
    * @param shown what the backend shows
    */
  final case class Entry(draw: CanvasSize => List[Paint], size: Option[CanvasSize], shown: List[Paint])

  val empty: Canvases = Canvases(Map.empty)

  extension (canvases: Canvases) {
    def isEmpty: Boolean = canvases.entries.isEmpty

    def remove(id: NodeId): Canvases = Canvases(canvases.entries - id)

    /** Keeps the function of a new `view`, and draws again when the size is known. The function can throw. */
    def redraw(id: NodeId, draw: CanvasSize => List[Paint]): (Canvases, List[Command]) = {
      val entry = canvases.entries.getOrElse(id, Entry(draw, none, List.empty))
      canvases.show(id, entry.copy(draw = draw))
    }

    /** Keeps the size. It draws nothing, so it cannot throw. */
    def resized(id: NodeId, size: CanvasSize): Canvases =
      Canvases(canvases.entries.updatedWith(id)(_.map(_.copy(size = size.some))))

    /** Draws for the size of the backend. The function can throw. It is `None` when no canvas has the ID. */
    def drawn(id: NodeId): Option[(Canvases, List[Command])] =
      canvases.entries.get(id).map(canvases.show(id, _))

    /** The drawing crosses only when it is a different one. */
    private def show(id: NodeId, entry: Entry): (Canvases, List[Command]) = {
      val paints = entry.size.fold(entry.shown)(entry.draw)
      (
        Canvases(canvases.entries.updated(id, entry.copy(shown = paints))),
        if (paints === entry.shown) List.empty else List(Command.SetDrawing(id, paints)),
      )
    }
  }

}
