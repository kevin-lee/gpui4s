package gpui4s.runtime

import cats.derived.*
import cats.{Eq, Show}

import scala.annotation.tailrec

/** Takes the item at `from` out of a list, and puts it back at `to`. `to` is the index after `from` is out. */
final private[gpui4s] case class Move(from: Int, to: Int) derives Eq, Show

/** Finds the moves that sort the children of a node.
  *
  * The arrays do not leave the functions that make them, so [[Moves.toSort]] is a pure function.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
private[gpui4s] object Moves {

  /** The smallest list of moves that brings the items into a new order.
    *
    * The items of a longest increasing subsequence stay, and each other item moves one time. There is no shorter list,
    * because a move changes the place of only 1 item relative to the others. For `n` items, it takes `n log n` steps.
    *
    * @param order for each new place, the place where the item is now. It has each number from 0 one time
    */
  def toSort(order: Array[Int]): List[Move] =
    if (isIncreasing(order, 1)) List.empty else moves(order, stays(order))

  @tailrec
  private def isIncreasing(order: Array[Int], at: Int): Boolean =
    at >= order.length || (order(at - 1) < order(at) && isIncreasing(order, at + 1))

  /** For each new place, if its item is in the longest increasing subsequence. */
  private def stays(order: Array[Int]): Array[Boolean] = {
    // `ends(n)` is the place with the smallest item at the end of an increasing subsequence of the length `n + 1`.
    val ends     = new Array[Int](order.length)
    val previous = new Array[Int](order.length)

    @tailrec
    def firstNotLess(item: Int, low: Int, high: Int): Int =
      if (low >= high) {
        low
      } else {
        val middle = (low + high) >>> 1
        if (order(ends(middle)) < item) firstNotLess(item, middle + 1, high) else firstNotLess(item, low, middle)
      }

    @tailrec
    def fill(at: Int, length: Int): Int =
      if (at >= order.length) {
        length
      } else {
        val place = firstNotLess(order(at), 0, length)
        previous(at) = if (place > 0) ends(place - 1) else -1
        ends(place) = at
        fill(at + 1, math.max(length, place + 1))
      }

    val result = new Array[Boolean](order.length)

    @tailrec
    def mark(at: Int): Unit =
      if (at >= 0) {
        result(at) = true
        mark(previous(at))
      } else {
        ()
      }

    val length = fill(0, 0)
    mark(if (length > 0) ends(length - 1) else -1)
    result
  }

  /** Goes through the new places from the first to the last. An item that moves goes directly after the item that must be
    * before it, and that item is already correct.
    *
    * An item that moved is in the slot of the last staying item before it. The slot 0 is in front of all items, and the
    * item at the place `p` has the slot `p + 1`. So a sum over the slots gives the index that an item has now.
    */
  private def moves(order: Array[Int], stay: Array[Boolean]): List[Move] = {
    val slots = SlotCounts.ofOnes(order.length)

    @tailrec
    def go(at: Int, lastStaying: Int, found: List[Move]): List[Move] =
      if (at >= order.length) {
        found.reverse
      } else {
        val slot = order(at) + 1
        if (stay(at)) {
          go(at + 1, slot, found)
        } else {
          val from = slots.before(slot)
          slots.add(slot, -1)
          val to   = slots.before(lastStaying + 1)
          slots.add(lastStaying, 1)
          go(at + 1, lastStaying, Move(from, to) :: found)
        }
      }

    go(0, 0, List.empty)
  }

  /** How many items each slot has, as a Fenwick tree: a change and a sum take `log n` steps. It is mutable. */
  final private class SlotCounts(tree: Array[Int]) {

    @tailrec
    private def addFrom(at: Int, change: Int): Unit =
      if (at < tree.length) {
        tree(at) += change
        addFrom(at + (at & -at), change)
      } else {
        ()
      }

    @tailrec
    private def sumTo(at: Int, sum: Int): Int =
      if (at > 0) sumTo(at - (at & -at), sum + tree(at)) else sum

    def add(slot: Int, change: Int): Unit = addFrom(slot + 1, change)

    /** The number of items in the slots before `slot`. */
    def before(slot: Int): Int = sumTo(slot, 0)
  }
  private object SlotCounts {

    /** `count + 1` slots. The slot 0 is empty, and each other slot has 1 item. */
    def ofOnes(count: Int): SlotCounts = {
      val counts = new SlotCounts(new Array[Int](count + 2))
      (1 to count).foreach(counts.add(_, 1))
      counts
    }
  }

}
