import sbt.*
import sbt.Keys.*

/** Puts the files of `protocol-fixtures/` into a Scala source of the tests of `gpui4s-protocol`.
  *
  * The tests are shared code, and there is no common way to read a file on Scala.js and on Scala Native.
  * A changed file changes the source, so sbt does not take the test results of the earlier file from its cache.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ProtocolFixtures {

  lazy val settings: Seq[Def.Setting[?]] = List(
    Test / sourceGenerators += Def
      .task[Seq[File]] {
        val fixtureDir = (LocalRootProject / baseDirectory).value / "protocol-fixtures"
        val output     = (Test / sourceManaged).value / "gpui4s" / "protocol" / "FixtureFiles.scala"
        IO.write(output, source(fixtureDir))
        Seq(output)
      }
      .taskValue
  )

  private def source(fixtureDir: File): String = {
    val entries = (fixtureDir ** "*")
      .get()
      .filter(_.isFile)
      .flatMap(file => IO.relativize(fixtureDir, file).map(_.replace('\\', '/') -> IO.read(file)))
      .sortBy { case (path, _) => path }
      .map { case (path, content) => s"    ${literal(path)} -> ${expression(content)}," }

    s"""package gpui4s.protocol
       |
       |/** The content of each file in `protocol-fixtures/`, by its path in that folder. */
       |object FixtureFiles {
       |  val all: Map[String, String] = Map(
       |${entries.mkString("\n")}
       |  )
       |}
       |""".stripMargin
  }

  /** A class file has at most 65535 bytes for a literal, so a long text has more than one. A character that is not ASCII
    * has at most 3 bytes. The compiler would join the parts of a `+`.
    */
  private val MaxLiteralLength: Int = 20000

  private def expression(text: String): String =
    if (text.length <= MaxLiteralLength) literal(text)
    else text.grouped(MaxLiteralLength).map(literal).mkString("List(", ", ", ").mkString")

  /** Writes a Scala string literal with only ASCII letters, digits and some signs as they are. */
  private def literal(text: String): String =
    text
      .map {
        case c if c.isLetterOrDigit && c < 128 => c.toString
        case c if " -_./".contains(c) => c.toString
        case c => f"\\u${c.toInt}%04x"
      }
      .mkString("\"", "", "\"")

}
