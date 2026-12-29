import ProjectInfo.scalaJsUseWebAssembly
import org.scalajs.sbtplugin.ScalaJSPlugin.autoImport.*
import sbt.*
import sbt.Keys.*

import scala.sys.process.{Process, ProcessLogger}

/** Builds the page of an app for a browser: the Rust shim with Cargo and `wasm-bindgen`, and the Scala.js output.
  *
  * It needs Cargo, the Rust target `wasm32-unknown-unknown`, and `wasm-bindgen` with the version of `rust/Cargo.toml`.
  * Only the tasks of this object need them. `compile` and `test` do not. The sbt plugin of step 9 of the design replaces
  * it.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object ShimWebBuild {

  lazy val shimWebProfile =
    settingKey[String]("The Cargo profile of the web shim: `dev` or `release`. `release` also uses `fullLinkJS`")

  lazy val shimWebModule =
    taskKey[File]("Builds the ECMAScript module of the web shim with Cargo and wasm-bindgen, and gives its folder")

  lazy val shimWebTestModule =
    taskKey[File]("The same as `shimWebModule`, with the functions that the browser test calls")

  lazy val webPage =
    taskKey[File]("Puts the page, the Scala.js output and the web shim into one folder")

  lazy val webTestPage =
    taskKey[File]("The same as `webPage`, with the shim of the browser test")

  lazy val webBrowserTest =
    taskKey[Unit]("Runs the browser test with the installed Chrome and Node.js 22 or later")

  private val WasmTarget = "wasm32-unknown-unknown"

  private val ModuleFileName = "gpui4s-shim-web.js"

  /** All pages use the same shim, so it belongs to the build and not to a project. */
  lazy val buildSettings: Seq[Def.Setting[?]] = List(
    ThisBuild / shimWebProfile := "dev",
    // Not cached by sbt: Cargo decides if the module is up to date.
    ThisBuild / shimWebModule := Def.uncached {
      buildShim(
        rustDir = (LocalRootProject / baseDirectory).value / "rust",
        profile = (ThisBuild / shimWebProfile).value,
        testSupport = false,
        log = streams.value.log,
      )
    },
    ThisBuild / shimWebTestModule := Def.uncached {
      buildShim(
        rustDir = (LocalRootProject / baseDirectory).value / "rust",
        profile = (ThisBuild / shimWebProfile).value,
        testSupport = true,
        log = streams.value.log,
      )
    },
  )

  /** For a project with an app that runs in a browser. */
  lazy val pageSettings: Seq[Def.Setting[?]] = List(
    Compile / scalaJSUseMainModuleInitializer := true,
    webPage := Def.uncached {
      val page   = makePage(
        html = webDir.value,
        scalaJsOutput = scalaJsOutput.value,
        shim = (ThisBuild / shimWebModule).value,
        page = target.value / "web-page" / variantName.value,
      )
      val server = webDir.value / "server.mjs"
      streams.value.log.info(s"Start a server for the page, and open the address that it prints: node $server $page")
      page
    },
    webTestPage := Def.uncached {
      makePage(
        html = webDir.value,
        scalaJsOutput = scalaJsOutput.value,
        shim = (ThisBuild / shimWebTestModule).value,
        page = target.value / "web-page" / s"${variantName.value}-test-support",
      )
    },
  )

  /** `apps` are the projects whose pages the test opens. The script gets each page as `<project ID>=<folder>`. */
  def browserTestSettings(apps: List[String]): Seq[Def.Setting[?]] = List(
    webBrowserTest := Def.uncached {
      val pages  =
        apps.map(app => (LocalProject(app) / webTestPage).map(page => s"$app=${page.getAbsolutePath}")).join.value
      val output = outputName((ThisBuild / scalaJsUseWebAssembly).value)
      val images = target.value / "web-screenshots" / output
      IO.createDirectory(images)
      run(
        List("node", (baseDirectory.value / "browser" / "browser-test.mjs").getAbsolutePath, output) ++
          List(images.getAbsolutePath) ++
          pages,
        baseDirectory.value,
        streams.value.log,
      )
    }
  )

  private lazy val webDir = Def.setting((LocalRootProject / baseDirectory).value / "examples" / "web")

  /** Each variant has its own folder, so a page never has files of another variant. */
  private lazy val variantName = Def.setting {
    s"${outputName((ThisBuild / scalaJsUseWebAssembly).value)}-${(ThisBuild / shimWebProfile).value}"
  }

  private lazy val scalaJsOutput = Def.taskIf {
    if ((ThisBuild / shimWebProfile).value == "release") (Compile / fullLinkJSOutput).value
    else (Compile / fastLinkJSOutput).value
  }

  private def makePage(html: File, scalaJsOutput: File, shim: File, page: File): File = {
    IO.copyFile(html / "index.html", page / "index.html")
    IO.copyDirectory(scalaJsOutput, page / "scala", overwrite = true)
    IO.copyDirectory(shim, page / "shim", overwrite = true)
    page
  }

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
