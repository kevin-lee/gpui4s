package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.ImageSource
import gpui4s.protocol.{Command, ImageId}

/** The images that the backend has, with the number of nodes that show each one.
  *
  * An image stays in the table until [[Images.settle]], also with no node. So an image that goes away and comes back in
  * the same pass keeps its ID, and its bytes do not cross again.
  *
  * @param nextId the ID of the next image. An ID is never used again
  * @author Kevin Lee
  * @since 2026-12-30
  */
final private[gpui4s] case class Images(nextId: Long, entries: Map[ImageSource, Images.Entry])
private[gpui4s] object Images {

  final case class Entry(id: ImageId, nodes: Int)

  val empty: Images = Images(1L, Map.empty)

  extension (images: Images) {

    /** One more node shows the image. The commands are empty when the backend has the image. */
    def acquire(source: ImageSource): (Images, ImageId, List[Command]) = images.entries.get(source) match {
      case Some(Entry(id, nodes)) =>
        (images.copy(entries = images.entries.updated(source, Entry(id, nodes + 1))), id, List.empty)
      case None =>
        val id = ImageId(images.nextId)
        (
          Images(images.nextId + 1L, images.entries.updated(source, Entry(id, 1))),
          id,
          List(Command.AddImage(id, source)),
        )
    }

    /** One node fewer shows the image. */
    def release(source: ImageSource): Images =
      images.copy(entries = images.entries.updatedWith(source)(_.map(entry => entry.copy(nodes = entry.nodes - 1))))

    /** Removes the images that no node shows. */
    def settle: (Images, List[Command]) = {
      val unused = images.entries.collect { case (source, Entry(id, nodes)) if nodes <= 0 => (id, source) }.toList
      if (unused.isEmpty) {
        (images, List.empty)
      } else {
        val sorted = unused.sortBy { case (id, _) => id.value }
        (
          images.copy(entries = images.entries -- sorted.map { case (_, source) => source }),
          sorted.map { case (id, _) => Command.RemoveImage(id) },
        )
      }
    }

    def isEmpty: Boolean = images.entries.isEmpty

    def sourceOf(id: ImageId): Option[ImageSource] =
      images.entries.collectFirst { case (source, entry) if entry.id === id => source }
  }

}
