package gpui4s.sbtplugin

import java.io.File

import hedgehog.*
import hedgehog.runner.*
import _root_.sbt.io.IO

/** @author Kevin Lee
  * @since 2027-01-02
  */
object PrebuiltShimSpec extends Properties {

  override def tests: List[Test] = List(
    property("the properties file gives the same linking options back", testProperties),
    example("a jar gives its library and its linking options", testUnpack),
    example("the same jar is unpacked 1 time", testOneTime),
    example("a changed jar with the same name gives another file and another identity", testChangedJar),
    example("a jar with a missing part gives an error that names the part", testBroken),
    example("a file that is no jar gives an error, and a correct jar works after it", testNoJar),
  )

  private val options = List("-framework", "AppKit", "-lc")

  def testProperties: Property =
    for {
      names <- Gen.string(Gen.alphaNum, Range.linear(1, 10)).list(Range.linear(0, 20)).log("names")
      linkingOptions = names.flatMap(name => List("-framework", name, s"-l$name"))
    } yield PrebuiltShim.parseProperties(PrebuiltShim.renderProperties(linkingOptions)) ==== Some(linkingOptions)

  def testUnpack: Result = IO.withTemporaryDirectory { folder =>
    val jar = makeJar(folder, library = Option("code"), properties = Option(PrebuiltShim.renderProperties(options)))
    PrebuiltShim.unpack(jar, folder / "unpacked") match {
      case Right(library) =>
        Result.all(
          List(
            library.linkingOptions ==== options,
            library.file.getName ==== "libgpui4s_shim_c.a",
            IO.read(library.file) ==== "code",
          )
        )
      case Left(error) => unexpected(error)
    }
  }

  def testOneTime: Result = IO.withTemporaryDirectory { folder =>
    val jar    = makeJar(folder, library = Option("code"), properties = Option(PrebuiltShim.renderProperties(options)))
    val first  = PrebuiltShim.unpack(jar, folder / "unpacked")
    // A second unpack would write the file again.
    first.foreach(library => IO.write(library.file, "marked"))
    val second = PrebuiltShim.unpack(jar, folder / "unpacked")
    Result.all(
      List(
        second ==== first,
        second.map(library => IO.read(library.file)) ==== Right("marked"),
        IO.listFiles(folder / "unpacked").length ==== 1,
      )
    )
  }

  def testChangedJar: Result = IO.withTemporaryDirectory { folder =>
    val properties = Option(PrebuiltShim.renderProperties(options))
    val first      = PrebuiltShim.unpack(makeJar(folder, library = Option("old"), properties), folder / "unpacked")
    val second     = PrebuiltShim.unpack(makeJar(folder, library = Option("new"), properties), folder / "unpacked")
    (first, second) match {
      case (Right(before), Right(after)) =>
        Result.all(
          List(
            List(before.identity, after.identity).distinct.length ==== 2,
            List(before.file, after.file).distinct.length ==== 2,
            IO.read(before.file) ==== "old",
            IO.read(after.file) ==== "new",
          )
        )
      case (Left(error), _) => unexpected(error)
      case (_, Left(error)) => unexpected(error)
    }
  }

  def testBroken: Result = IO.withTemporaryDirectory { folder =>
    val properties = PrebuiltShim.renderProperties(options)
    def reason(library: Option[String], properties: Option[String]): Either[ShimError, ShimLibrary] =
      PrebuiltShim.unpack(makeJar(folder, library, properties), folder / "unpacked")
    val jar = folder / "shim.jar"
    Result.all(
      List(
        reason(Option.empty, Option(properties)) ====
          Left(ShimError.BrokenArtifact(jar, "it has no gpui4s-shim/libgpui4s_shim_c.a")),
        reason(Option("code"), Option.empty) ====
          Left(ShimError.BrokenArtifact(jar, "it has no gpui4s-shim/shim.properties")),
        reason(Option("code"), Option("other=1\n")) ====
          Left(ShimError.BrokenArtifact(jar, "gpui4s-shim/shim.properties has no linking-options")),
      )
    )
  }

  def testNoJar: Result = IO.withTemporaryDirectory { folder =>
    val missing = PrebuiltShim.unpack(folder / "missing.jar", folder / "unpacked")
    val jar     = makeJar(folder, library = Option("code"), properties = Option(PrebuiltShim.renderProperties(options)))
    val correct = PrebuiltShim.unpack(jar, folder / "unpacked")
    Result.all(
      List(
        Result.assert(missing.isLeft),
        correct.map(library => IO.read(library.file)) ==== Right("code"),
      )
    )
  }

  extension (folder: File) {
    private def /(name: String): File = new File(folder, name)
  }

  private def unexpected(error: ShimError): Result = Result.failure.log(error.render)

  /** Each call writes the same file, as a new snapshot does. */
  private def makeJar(folder: File, library: Option[String], properties: Option[String]): File = {
    val jar   = folder / "shim.jar"
    val parts = List(
      library.map(text => (folder / "library", text, PrebuiltShim.LibraryPath)),
      properties.map(text => (folder / "properties", text, PrebuiltShim.PropertiesPath)),
    ).flatten
    parts.foreach { case (file, text, _) => IO.write(file, text) }
    IO.zip(parts.map { case (file, _, path) => file -> path }, jar, Option(0L))
    jar
  }

}
