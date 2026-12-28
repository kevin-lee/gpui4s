package gpui4s.runtime

import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object MovesSpec extends Properties {

  override def tests: List[Test] = List(
    property("the moves give the new order, and there are no more than necessary", testRandom).config(
      _.copy(testLimit = 500)
    ),
    example("a sorted list needs no move", testSorted),
    example("1 item to another place is 1 move", testOne),
    example("a reversed list of 10000 items needs 9999 moves", testReversed),
  )

  /** Does what the backend does for `MoveChild`. */
  private def applyMoves(items: Vector[Int], moves: List[Move]): Vector[Int] =
    moves.foldLeft(items) {
      case (items, Move(from, to)) =>
        items.patch(from, Vector.empty, 1).patch(to, items.slice(from, from + 1), 0)
    }

  /** The length of the longest increasing subsequence, in the simple way with `n * n` steps. */
  private def longestIncreasing(order: List[Int]): Int =
    order
      .foldLeft(List.empty[(Int, Int)]) { (ends, item) =>
        val longest = ends.collect { case (end, length) if end < item => length }.maxOption.getOrElse(0)
        (item, longest + 1) :: ends
      }
      .map { case (_, length) => length }
      .maxOption
      .getOrElse(0)

  def testRandom: Property =
    for {
      weights <- Gen.list(Gen.int(Range.constant(0, 1000)), Range.linear(0, 30)).log("weights")
    } yield {
      val order = weights.zipWithIndex.sorted.map { case (_, index) => index }
      val moves = Moves.toSort(order.toArray)
      Result.all(
        List(
          applyMoves(order.indices.toVector, moves) ==== order.toVector,
          moves.length ==== order.length - longestIncreasing(order),
        )
      )
    }

  def testSorted: Result = Result.all(
    List(
      Moves.toSort(Array.empty) ==== List.empty,
      Moves.toSort(Array(0)) ==== List.empty,
      Moves.toSort(Array(0, 1, 2)) ==== List.empty,
    )
  )

  def testOne: Result = Result.all(
    List(
      Moves.toSort(Array(1, 2, 3, 0)) ==== List(Move(0, 3)),
      Moves.toSort(Array(3, 0, 1, 2)) ==== List(Move(3, 0)),
      Moves.toSort(Array(0, 2, 3, 1, 4)) ==== List(Move(1, 3)),
    )
  )

  def testReversed: Result = {
    val order = Array.tabulate(10000)(9999 - _)
    Moves.toSort(order).length ==== 9999
  }

}
