import ProjectInfo.scalaJsUseWebAssembly
import org.scalajs.sbtplugin.ScalaJSPlugin.autoImport.*
import sbt.*
import sbt.Keys.*

import scala.sys.process.{Process, ProcessLogger}

/** Builds the page of the web spike: the Rust shim with Cargo and `wasm-bindgen`, and the Scala.js output.
  *
  * This is the build code of the web spike (step 2 of the design). It needs Cargo, the Rust target
  * `wasm32-unknown-unknown`, and `wasm-bindgen` with the version of `rust/Cargo.toml`. Only the tasks of this
  * object need them. `compile` and `test` of the spike do not. The sbt plugin of step 9 of the design replaces it.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ShimWebBuild {

  lazy val shimWebProfile =
    settingKey[String]("The Cargo profile of the web shim: `dev` or `release`. `release` also uses `fullLinkJS`")

  lazy val shimWebModule =
    taskKey[File]("Builds the ECMAScript module of the web shim with Cargo and wasm-bindgen, and gives its folder")

  lazy val spikeWebPage =
    taskKey[File]("Puts the page, the Scala.js output and the web shim into one folder")

  lazy val spikeWebBrowserTest =
    taskKey[Unit]("Runs the browser test of the web spike with the installed Chrome and Node.js 22 or later")

  private val WasmTarget = "wasm32-unknown-unknown"

  private val ModuleFileName = "gpui4s-shim-web.js"

  /** `Compile` has the normal shim. `Test` has the shim with the `test-support` feature, for the browser test. */
  lazy val settings: Seq[Def.Setting[?]] =
    List(
      shimWebProfile := "dev",
      Compile / scalaJSUseMainModuleInitializer := true,
      spikeWebBrowserTest := Def.uncached {
        val page   = (Test / spikeWebPage).value
        val output = outputName((ThisBuild / scalaJsUseWebAssembly).value)
        val script = baseDirectory.value / "browser" / "browser-test.mjs"
        run(
          List("node", script.getAbsolutePath, page.getAbsolutePath, output, s"${page.getAbsolutePath}.png"),
          baseDirectory.value,
          streams.value.log,
        )
      },
    ) ++
      inConfig(Compile)(configSettings(testSupport = false)) ++
      inConfig(Test)(configSettings(testSupport = true))

  private def configSettings(testSupport: Boolean): Seq[Def.Setting[?]] = List(
    // Not cached by sbt: Cargo decides if the module is up to date.
    shimWebModule := Def.uncached {
      buildShim(
        rustDir = (LocalRootProject / baseDirectory).value / "rust",
        profile = shimWebProfile.value,
        testSupport = testSupport,
        log = streams.value.log,
      )
    },
    spikeWebPage := Def.uncached {
      val shim          = shimWebModule.value
      val profile       = shimWebProfile.value
      val scalaJsOutput = Def.taskIf {
        if (shimWebProfile.value == "release") (Compile / fullLinkJSOutput).value
        else (Compile / fastLinkJSOutput).value
      }.value
      val output        = outputName((ThisBuild / scalaJsUseWebAssembly).value)
      val variant       = if (testSupport) "-test-support" else ""
      // Each variant has its own folder, so a page never has files of another variant.
      val page          = target.value / "web-page" / s"$output-$profile$variant"
      IO.copyDirectory(baseDirectory.value / "src" / "main" / "web", page, overwrite = true)
      IO.copyDirectory(scalaJsOutput, page / "scala", overwrite = true)
      IO.copyDirectory(shim, page / "shim", overwrite = true)
      streams.value.log.info(s"The page is in $page")
      page
    },
  )

  private def outputName(useWebAssembly: Boolean): String = if (useWebAssembly) "WebAssembly" else "JavaScript"

  /** Both variants of the shim have the same file name in the Cargo target folder.
    * So only one build runs at a time, and it copies its result with `wasm-bindgen` before the next build.
    */
  private def buildShim(rustDir: File, profile: String, testSupport: Boolean, log: Logger): File = synchronized {
    val profileDir = if (profile == "dev") "debug" else profile
    val features   = if (testSupport) List("--features", "test-support") else Nil
    val variant    = if (testSupport) "-test-support" else ""
    val wasmFile   = rustDir / "target" / WasmTarget / profileDir / "gpui4s_shim_web.wasm"
    val moduleDir  = rustDir / "target" / "wasm-bindgen" / s"$profileDir$variant"
    run(
      List("cargo", "build", "--locked", "--package", "gpui4s-shim-web") ++
        List("--target", WasmTarget, "--profile", profile) ++
        features,
      rustDir,
      log,
    )
    run(
      List("wasm-bindgen", "--target", "web", "--out-dir", moduleDir.getAbsolutePath, wasmFile.getAbsolutePath),
      rustDir,
      log,
    )
    // The page imports this module. It calls the module that `wasm-bindgen` made.
    IO.copyFile(rustDir / "gpui4s-shim-web" / "js" / ModuleFileName, moduleDir / ModuleFileName)
    moduleDir
  }

  private def run(command: List[String], directory: File, log: Logger): Unit = {
    log.info(s"Running in $directory: ${command.mkString(" ")}")
    val exitCode = Process(command, directory).!(ProcessLogger(line => log.info(line), line => log.info(line)))
    if (exitCode != 0)
      sys.error(s"The command failed with the exit code $exitCode: ${command.mkString(" ")}")
  }

}
