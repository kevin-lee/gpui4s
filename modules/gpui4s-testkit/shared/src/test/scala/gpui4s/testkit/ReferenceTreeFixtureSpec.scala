package gpui4s.testkit

import gpui4s.protocol.{CommandCodec, FixtureFiles}
import hedgehog.*
import hedgehog.runner.*

import scala.annotation.tailrec

/** Compares [[ReferenceTree]] with the files in `protocol-fixtures/trees/`.
  *
  * The Rust tests in `rust/gpui4s-shim-core/src/tree_tests.rs` compare the retained tree of the shim with the same
  * files, and they write the files. So a file that both sides accept shows that the 2 trees agree.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ReferenceTreeFixtureSpec extends Properties {

  private val Folder: String      = "trees/"
  private val ErrorPrefix: String = "# error "

  private val files: List[(String, String)] =
    FixtureFiles.all.toList.filter { case (path, _) => path.startsWith(Folder) }.sortBy { case (path, _) => path }

  override def tests: List[Test] =
    example("the files have all errors", testCoverage) ::
      files.map { case (path, content) => example(path, testFile(content)) }

  /** One batch of a file, with what each tree must give for it. */
  final private case class Step(batch: Array[Byte], error: Option[String], tree: String)

  private def normalized(hex: List[String]): String = hex.mkString(" ").split("\\s+").filter(_.nonEmpty).mkString(" ")

  private def toBytes(hex: String): Array[Byte] =
    hex.split(" ").filter(_.nonEmpty).map(byte => Integer.parseInt(byte, 16).toByte)

  private def toHex(bytes: Array[Byte]): String = bytes.map(byte => f"${byte & 0xff}%02x").mkString(" ")

  /** A line that starts with `#` starts a part. The lines after it have the bytes of the part. */
  private def steps(content: String): List[Step] = {
    @tailrec
    def go(lines: List[String], done: List[Step]): List[Step] = lines match {
      case "# batch" :: rest =>
        val (batch, afterBatch) = rest.span(!_.startsWith("#"))
        val (error, afterError) = afterBatch.span(_.startsWith(ErrorPrefix))
        val (tree, next)        = afterError.drop(1).span(!_.startsWith("#"))
        val step = Step(toBytes(normalized(batch)), error.headOption.map(_.stripPrefix(ErrorPrefix)), normalized(tree))
        go(next, step :: done)
      case _ => done.reverse
    }
    go(content.split("\n").toList, List.empty)
  }

  private def testFile(content: String): Result = {
    val all          = steps(content)
    val (_, results) = all.foldLeft((ReferenceTree.empty, List.empty[Result])) {
      case ((tree, results), step) =>
        val applied = tree.applyBatch(step.batch)
        val next    = applied.getOrElse(tree)
        val result  = Result.all(
          List(
            applied.left.toOption.map(_.message) ==== step.error,
            toHex(CommandCodec.encode(next.toCommands)) ==== step.tree,
          )
        )
        (next, result.log(s"batch ${results.length.toString}") :: results)
    }
    Result.all(Result.assert(all.nonEmpty).log("the file has no batch") :: results)
  }

  /** Each error of [[ReferenceError]] is in a file. `ordinal` is the place of a case in the enum. */
  def testCoverage: Result = {
    val errors = files.flatMap {
      case (_, content) =>
        steps(content)
          .foldLeft((ReferenceTree.empty, List.empty[Int])) {
            case ((tree, errors), step) =>
              tree.applyBatch(step.batch) match {
                case Right(next) => (next, errors)
                case Left(error) => (tree, error.ordinal :: errors)
              }
          } match {
          case (_, errors) => errors
        }
    }
    // `NotDecoded` is the first case, and `NoCloseQuestion` is the last one.
    errors.distinct.sorted ==== (0 to 11).toList
  }

}
