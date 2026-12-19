package gpui4s.spike.desktop

import cats.syntax.all.*

/** Work that uses the garbage collector: it allocates objects, runs a collection, and checks the objects.
  * The spike runs it in the callback of the shim and on a second thread.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object GcWork {

  val BlockCount: Int = 256

  val BlockSize: Int = 1024

  /** The number of bytes that one call of [[allocateAndCollect]] allocates and checks. */
  val TotalBytes: Long = BlockCount.toLong * BlockSize.toLong

  private def valueOfBlock(index: Int): Byte = (index % 127).toByte

  /** Allocates [[BlockCount]] arrays of [[BlockSize]] bytes, fills them, and runs a garbage collection.
    *
    * @return the number of bytes that still have their value after the collection.
    *         It is [[TotalBytes]] when the collection did not damage a live object.
    */
  def allocateAndCollect(): Long = {
    val blocks = List.tabulate(BlockCount)(index => Array.fill[Byte](BlockSize)(valueOfBlock(index)))
    System.gc()
    blocks.zipWithIndex.foldLeft(0L) {
      case (correctBytes, (block, index)) =>
        val expected = valueOfBlock(index)
        correctBytes + block.count(_ === expected).toLong
    }
  }

}
