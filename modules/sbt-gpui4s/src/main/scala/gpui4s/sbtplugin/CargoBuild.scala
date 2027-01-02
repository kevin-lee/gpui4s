package gpui4s.sbtplugin

import java.io.File

import scala.sys.process.{Process, ProcessLogger}
import scala.util.Try

/** A build of the Rust shim with Cargo. `rustFlags` are options for each crate, and they replace `RUSTFLAGS`.
  *
  * @author Kevin Lee
  * @since 2027-01-02
  */
final case class CargoBuild(
  rustDir: File,
  profile: CargoProfile,
  features: List[String],
  rustFlags: List[String],
)
object CargoBuild {

  /** rustc prints the system libraries and the frameworks of a static library after this text. */
  val NativeStaticLibsMarker: String = "native-static-libs:"

  /** Cargo reads the options from this variable. An option can have spaces there. */
  private val RustFlagsVariable  = "CARGO_ENCODED_RUSTFLAGS"
  private val RustFlagsSeparator = "\u001f"

  /** Hides the folder of the downloaded crates from the texts of the library, for example the place of a panic. */
  def hideCargoHome(cargoHome: File): String =
    s"--remap-path-prefix=${cargoHome.getAbsolutePath}=/cargo"

  /** The last line wins, because Cargo can print the note again for a fresh build. */
  def parseLinkingOptions(lines: List[String]): Option[List[String]] =
    lines
      .findLast(_.contains(NativeStaticLibsMarker))
      .map { line =>
        line
          .substring(line.indexOf(NativeStaticLibsMarker) + NativeStaticLibsMarker.length)
          .trim
          .split("\\s+")
          .toList
          .filter(_.nonEmpty)
      }

  extension (build: CargoBuild) {

    /** Libraries with other features have the same file name, so each list of features has its own target folder. */
    def targetDir: File = {
      val target = new File(build.rustDir, "target")
      build.features match {
        case Nil => target
        case features => new File(target, features.mkString("-"))
      }
    }

    def libraryFile: File =
      new File(new File(build.targetDir, build.profile.folderName), ShimLibrary.FileName)

    def command: List[String] = {
      val features = build.features match {
        case Nil => Nil
        case names => List("--features", names.mkString(","))
      }
      List("cargo", "rustc", "--locked", "--package", "gpui4s-shim-c", "--lib") ++
        List("--profile", build.profile.profileName) ++
        List("--target-dir", build.targetDir.getAbsolutePath) ++
        features ++
        List("--", "--print", "native-static-libs")
    }

    def environment: List[(String, String)] = build.rustFlags match {
      case Nil => Nil
      case flags => List(RustFlagsVariable -> flags.mkString(RustFlagsSeparator))
    }

    /** Runs Cargo, which decides if the library is up to date. `log` gets each line that Cargo prints. */
    def run(log: String => Unit): Either[ShimError, ShimLibrary] =
      for {
        _ <- Either.cond(
               new File(build.rustDir, "Cargo.toml").isFile,
               (),
               ShimError.NoCargoWorkspace(build.rustDir),
             )
        _ = log(s"Running in ${build.rustDir.toString}: ${build.command.mkString(" ")}")
        ended <- runCommand(log)
        (exitCode, lines) = ended
        library <- build.libraryFrom(exitCode, lines)
      } yield library

    /** Reads the result of a finished Cargo from its exit code and from the lines that it printed. */
    def libraryFrom(exitCode: Int, lines: List[String]): Either[ShimError, ShimLibrary] = {
      val file = build.libraryFile
      exitCode match {
        case 0 =>
          for {
            linkingOptions <- parseLinkingOptions(lines).toRight(ShimError.NoLinkingOptions(build.command))
            _              <- Either.cond(file.isFile, (), ShimError.NoLibraryFile(file))
          } yield ShimLibrary(file, linkingOptions, s"${file.length.toString}-${file.lastModified.toString}")
        case code => Left(ShimError.CargoFailed(build.command, code))
      }
    }

    private def runCommand(log: String => Unit): Either[ShimError, (Int, List[String])] = {
      // Cargo writes its progress and the notes of rustc to the standard error stream.
      val errorLines = new java.util.concurrent.ConcurrentLinkedQueue[String]()
      val logger     = ProcessLogger(
        line => log(line),
        line => {
          val _ = errorLines.add(line)
          log(line)
        },
      )
      Try(Process(build.command, build.rustDir, build.environment*).!(logger))
        .toEither
        .left
        .map(failure => ShimError.CargoNotStarted(build.command, failure.toString))
        .map(exitCode => (exitCode, errorLines.toArray(Array.empty[String]).toList))
    }
  }
}
