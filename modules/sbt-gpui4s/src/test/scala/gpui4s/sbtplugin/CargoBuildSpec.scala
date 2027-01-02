package gpui4s.sbtplugin

import java.io.File

import hedgehog.*
import hedgehog.runner.*
import _root_.sbt.io.IO

/** @author Kevin Lee
  * @since 2027-01-02
  */
object CargoBuildSpec extends Properties {

  override def tests: List[Test] = List(
    property("the linking options come from the last note of rustc", testParse),
    example("no note gives no linking options", testNoNote),
    example("the normal library uses the target folder of Cargo", testNormal),
    example("each list of features has its own target folder", testFeatures),
    example("the options of rustc reach each crate, also with a space", testRustFlags),
    example("a folder with no Cargo workspace gives an error, and Cargo does not start", testNoWorkspace),
    example("the result of Cargo is the library, or the reason why there is none", testResult),
  )

  private val rustDir = new File("/gpui4s/rust")

  def testParse: Property =
    for {
      options <-
        Gen.string(Gen.alphaNum, Range.linear(1, 10)).map(name => s"-l$name").list(Range.linear(1, 10)).log("options")
      spaces  <- Gen.string(Gen.constant(' '), Range.linear(1, 3)).log("spaces")
    } yield {
      val lines = List(
        "   Compiling gpui4s-shim-c",
        "note: native-static-libs: -lold",
        s"note: native-static-libs: ${options.mkString(spaces)}$spaces",
        "    Finished",
      )
      CargoBuild.parseLinkingOptions(lines) ==== Some(options)
    }

  def testNoNote: Result =
    CargoBuild.parseLinkingOptions(List("   Compiling gpui4s-shim-c", "    Finished")) ==== None

  def testNormal: Result = {
    val build = CargoBuild(rustDir, CargoProfile.Prebuilt, Nil, Nil)
    Result.all(
      List(
        build.command.mkString(" ") ====
          "cargo rustc --locked --package gpui4s-shim-c --lib --profile prebuilt --target-dir /gpui4s/rust/target " +
          "-- --print native-static-libs",
        build.libraryFile ==== new File("/gpui4s/rust/target/prebuilt/libgpui4s_shim_c.a"),
        build.environment ==== Nil,
      )
    )
  }

  def testFeatures: Result = {
    val build = CargoBuild(rustDir, CargoProfile.Dev, List("test-support"), Nil)
    Result.all(
      List(
        build.command.mkString(" ") ====
          "cargo rustc --locked --package gpui4s-shim-c --lib --profile dev " +
          "--target-dir /gpui4s/rust/target/test-support --features test-support -- --print native-static-libs",
        build.libraryFile ==== new File("/gpui4s/rust/target/test-support/debug/libgpui4s_shim_c.a"),
      )
    )
  }

  def testRustFlags: Result = {
    val flag = CargoBuild.hideCargoHome(new File("/a person/.cargo"))
    CargoBuild(rustDir, CargoProfile.Prebuilt, Nil, List(flag, "-Cdebuginfo=0")).environment ====
      List("CARGO_ENCODED_RUSTFLAGS" -> "--remap-path-prefix=/a person/.cargo=/cargo\u001f-Cdebuginfo=0")
  }

  def testNoWorkspace: Result = IO.withTemporaryDirectory { folder =>
    CargoBuild(folder, CargoProfile.Dev, Nil, Nil).run(_ => ()) ==== Left(ShimError.NoCargoWorkspace(folder))
  }

  def testResult: Result = IO.withTemporaryDirectory { folder =>
    val build   = CargoBuild(folder, CargoProfile.Dev, Nil, Nil)
    val file    = build.libraryFile
    val note    = List("note: native-static-libs: -lc")
    val noFile  = build.libraryFrom(0, note)
    IO.write(file, "code")
    val first   = build.libraryFrom(0, note)
    IO.write(file, "more code")
    val changed = build.libraryFrom(0, note)
    Result.all(
      List(
        noFile ==== Left(ShimError.NoLibraryFile(file)),
        build.libraryFrom(101, note) ==== Left(ShimError.CargoFailed(build.command, 101)),
        build.libraryFrom(0, Nil) ==== Left(ShimError.NoLinkingOptions(build.command)),
        first.map(library => (library.file, library.linkingOptions)) ==== Right((file, List("-lc"))),
        List(first, changed).map(_.map(_.identity)).distinct.length ==== 2,
      )
    )
  }

}
