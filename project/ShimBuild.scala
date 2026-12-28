import sbt.*
import sbt.Keys.*

import scala.collection.mutable.ListBuffer
import scala.scalanative.sbtplugin.ScalaNativePlugin.autoImport.*
import scala.sys.process.{Process, ProcessLogger}

/** Builds the Rust shim with Cargo, and gives the static library and its linking options to Scala Native.
  *
  * Only a project that links an app or a headless test uses it. The libraries of gpui4s do not. It needs Cargo and full
  * Xcode with the Metal Toolchain. The sbt plugin of step 9 of the design replaces it.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object ShimBuild {

  /** The static library of the shim, the options that link it, and a text that changes when the file changes. */
  final case class ShimLibrary(file: File, linkingOptions: List[String], identity: String)

  lazy val shimCargoProfile =
    settingKey[String]("The Cargo profile of the Rust shim: `dev` or `release`")

  lazy val shimLibrary =
    taskKey[ShimLibrary]("Builds the static library of the Rust shim with Cargo")

  private val LibraryFileName = "libgpui4s_shim_c.a"

  /** rustc prints the system libraries and the frameworks of a static library after this text. */
  private val NativeStaticLibsMarker = "native-static-libs:"

  /** The `nativeConfig` of the project, without the changes of a configuration.
    * `Test` extends `Compile`. If `Test / nativeConfig` started from its own earlier value,
    * it would get the library of `Compile` too, and the link would have each symbol 2 times.
    */
  private val projectNativeConfig = Scope(This, Zero, Zero, Zero) / nativeConfig

  /** `Compile` links the normal library. `Test` links the library with the `test-support` feature. */
  lazy val settings: Seq[Def.Setting[?]] =
    List(shimCargoProfile := "dev") ++
      inConfig(Compile)(configSettings(testSupport = false)) ++
      inConfig(Test)(configSettings(testSupport = true))

  private def configSettings(testSupport: Boolean): Seq[Def.Setting[?]] = List(
    // Not cached by sbt: Cargo decides if the library is up to date.
    shimLibrary := Def.uncached {
      build(
        rustDir = (LocalRootProject / baseDirectory).value / "rust",
        profile = shimCargoProfile.value,
        testSupport = testSupport,
        log = streams.value.log,
      )
    },
    nativeConfig := Def.uncached {
      val library = shimLibrary.value
      projectNativeConfig
        .value
        // An app can run Scala code on a second thread while the main thread is inside the shim.
        .withMultithreading(true)
        .withLinkingOptions(_ ++ (library.file.getAbsolutePath :: library.linkingOptions))
        /* sbt 2 caches the result of `nativeLink` by the value of `nativeConfig`, and Scala Native skips the link
         * when the configuration and the class path did not change. Both do not look at the content of a library.
         * This property changes when the library file changes, so that a new library causes a new link.
         * No Scala code reads it.
         */
        .withLinktimeProperties(_ + ("gpui4s.shim.library" -> library.identity))
    },
  )

  private def build(rustDir: File, profile: String, testSupport: Boolean, log: Logger): ShimLibrary = {
    // Both variants of the library have the same file name, so each variant has its own target folder.
    val targetDir  = if (testSupport) rustDir / "target" / "test-support" else rustDir / "target"
    val profileDir = if (profile == "dev") "debug" else profile
    val features   = if (testSupport) List("--features", "test-support") else Nil
    val command    =
      List("cargo", "rustc", "--locked", "--package", "gpui4s-shim-c", "--lib", "--profile", profile) ++
        List("--target-dir", targetDir.getAbsolutePath) ++
        features ++
        List("--", "--print", "native-static-libs")

    log.info(s"Running in $rustDir: ${command.mkString(" ")}")
    // Cargo writes its progress and the notes of rustc to the standard error stream.
    val errorLines = ListBuffer.empty[String]
    val exitCode   = Process(command, rustDir).!(
      ProcessLogger(
        line => log.info(line),
        line => {
          errorLines.synchronized(errorLines += line)
          log.info(line)
        },
      )
    )
    if (exitCode != 0)
      sys.error(s"Cargo failed with the exit code $exitCode: ${command.mkString(" ")}")

    val linkingOptions = errorLines
      .synchronized(errorLines.toList)
      .findLast(_.contains(NativeStaticLibsMarker))
      .map { line =>
        line.substring(line.indexOf(NativeStaticLibsMarker) + NativeStaticLibsMarker.length).trim.split("\\s+").toList
      }
      .getOrElse(sys.error(s"Cargo did not print `$NativeStaticLibsMarker`: ${command.mkString(" ")}"))

    val file = targetDir / profileDir / LibraryFileName
    if (!file.isFile)
      sys.error(s"Cargo did not make the static library: $file")

    ShimLibrary(file, linkingOptions, s"${file.length}-${file.lastModified}")
  }

}
