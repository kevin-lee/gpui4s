import sbtcrossproject.CrossProject
import ProjectInfo.*

ThisBuild / scalaVersion := props.ScalaVersion
ThisBuild / version := props.ProjectVersion
ThisBuild / organization := props.Org
ThisBuild / organizationName := props.OrgName
ThisBuild / developers := List(
  Developer(
    props.GitHubUsername,
    "Kevin Lee",
    "kevin.code@kevinlee.io",
    uri(s"https://github.com/${props.GitHubUsername}"),
  )
)
ThisBuild / homepage := uri(s"https://github.com/${props.GitHubUsername}/${props.RepoName}").some
ThisBuild / scmInfo :=
  ScmInfo(
    uri(s"https://github.com/${props.GitHubUsername}/${props.RepoName}"),
    s"https://github.com/${props.GitHubUsername}/${props.RepoName}.git",
  ).some

ThisBuild / scalaJsUseWebAssembly := false

/* Each Scala Native link loads a whole program and holds about 0.35 GB of the heap of sbt.
 * With no limit, sbt links all test programs at once, and they fill the heap (see `.jvmopts`).
 */
Global / concurrentRestrictions += Tags.limit(NativeTags.Link, 2)

ShimWebBuild.buildSettings

/* The parts of `testFull`. The workflows in `.github/workflows/` run them on different machines.
 * `testJs` needs Node.js, and `testNative` needs clang. `testDesktop` links the Rust shim, so it needs what `testRuntime` needs.
 * `all` runs the tests of each project, also when another one fails.
 * Add a new project to one of them, or CI does not test it.
 */
addCommandAlias(
  "testJs",
  List(
    "coreJS/testFull",
    "protocolJS/testFull",
    "runtimeJS/testFull",
    "testkitJS/testFull",
    "catsEffect3JS/testFull",
    "benchmarkJS/testFull",
    "counterJS/testFull",
    "effectsJS/testFull",
    "todoJS/testFull",
    "peopleJS/testFull",
    "boardJS/testFull",
    "filesJS/testFull",
    "notesJS/testFull",
  ).mkString("all ", " ", ""),
)
addCommandAlias(
  "testNative",
  List(
    "coreNative/testFull",
    "protocolNative/testFull",
    "runtimeNative/testFull",
    "testkitNative/testFull",
    "catsEffect3Native/testFull",
    "benchmarkNative/testFull",
  ).mkString("all ", " ", ""),
)
addCommandAlias(
  "testDesktop",
  List(
    "testRuntimeNative/testFull",
    "counterNative/testFull",
    "effectsNative/testFull",
    "todoNative/testFull",
    "peopleNative/testFull",
    "boardNative/testFull",
    "filesNative/testFull",
    "notesNative/testFull",
  ).mkString("all ", " ", ""),
)

/* The tests of the sbt plugin with no app. They need only Java. The task `scripted` builds an app with the plugin (see
 * `sbtGpui4s`), and it is not a part of `testFull`.
 */
addCommandAlias("testPlugin", "sbtGpui4s/testFull")

/* Publishes what a desktop app on macOS arm64 needs, with an optimized build of the Rust shim that takes some minutes.
 * With no option, sbt writes into `~/.ivy2/local`, which all projects of this computer share.
 * Start sbt with `-Dsbt.ivy.home=<folder>` to write into `<folder>/local`.
 */
addCommandAlias(
  "publishDesktop",
  List(
    "coreNative/publishLocal",
    "protocolNative/publishLocal",
    "runtimeNative/publishLocal",
    "shimMacosArm64/publishLocal",
    "sbtGpui4s/publishLocal",
  ).mkString("; ", "; ", ""),
)

/* Runs the tests of the Scala.js projects on the WebAssembly output. It needs Node.js 25 or later.
 * When a test fails, the commands after it do not run, so `scalaJsUseWebAssembly` stays `true` until the next `reload`.
 */
addCommandAlias(
  "testWasm",
  List(
    "set ThisBuild / ProjectInfo.scalaJsUseWebAssembly := true",
    "coreJS/test",
    "protocolJS/test",
    "runtimeJS/test",
    "testkitJS/test",
    "catsEffect3JS/test",
    "benchmarkJS/test",
    "counterJS/test",
    "effectsJS/test",
    "todoJS/test",
    "peopleJS/test",
    "boardJS/test",
    "filesJS/test",
    "notesJS/test",
    "set ThisBuild / ProjectInfo.scalaJsUseWebAssembly := false",
  ).mkString("; ", "; ", ""),
)

/* Runs the browser test of the examples and of the `js/` backend for the JavaScript output and for the WebAssembly output.
 * It needs the installed Chrome, Node.js 22 or later, Cargo and `wasm-bindgen` (see `ShimWebBuild`).
 * When a test fails, `scalaJsUseWebAssembly` can stay `true`, as for `testWasm`.
 */
addCommandAlias(
  "testBrowser",
  List(
    "webTestJS/webBrowserTest",
    "set ThisBuild / ProjectInfo.scalaJsUseWebAssembly := true",
    "webTestJS/webBrowserTest",
    "set ThisBuild / ProjectInfo.scalaJsUseWebAssembly := false",
  ).mkString("; ", "; ", ""),
)

lazy val root = (project in file("."))
  .settings(
    name := props.ProjectName
  )
  .settings(noPublish)
  .aggregate(
    coreJs,
    coreNative,
    protocolJs,
    protocolNative,
    runtimeJs,
    runtimeNative,
    testkitJs,
    testkitNative,
    catsEffect3Js,
    catsEffect3Native,
    benchmarkJs,
    benchmarkNative,
    testRuntimeNative,
    counterJs,
    counterNative,
    effectsJs,
    effectsNative,
    todoJs,
    todoNative,
    peopleJs,
    peopleNative,
    boardJs,
    boardNative,
    filesJs,
    filesNative,
    notesJs,
    notesNative,
    webTestJs,
    sbtGpui4s,
    shimMacosArm64,
  )

lazy val core = module("core", crossProject(JSPlatform, NativePlatform))
  .settings(
    libraryDependencies ++=
      libs.refined4sAll.value ++
        libs.extrasAll.value ++
        List(
          libs.cats.value,
          libs.kittens.value,
        )
  )

lazy val coreJs     = core.js.settings(jsSettings)
lazy val coreNative = core.native.settings(nativeSettings)

lazy val protocol = module("protocol", crossProject(JSPlatform, NativePlatform))
  .settings(ProtocolFixtures.settings)
  // kittens derives the instances of `Command`, and each case needs 1 inline. The default limit is 32.
  .settings(scalacOptions += "-Xmax-inlines:64")
  .dependsOn(core % props.IncludeTest)

lazy val protocolJs     = protocol.js.settings(jsSettings)
lazy val protocolNative = protocol.native.settings(nativeSettings)

lazy val runtime = module("runtime", crossProject(JSPlatform, NativePlatform))
  .settings(
    libraryDependencies ++=
      libs.effectieAll.value ++
        libs.tests.munit.value ++
        libs.tests.catsEffect.value
  )
  .dependsOn(protocol % props.IncludeTest)

lazy val runtimeJs     = runtime.js.settings(jsSettings)
lazy val runtimeNative = runtime.native.settings(nativeSettings)

lazy val testkit = module("testkit", crossProject(JSPlatform, NativePlatform))
  .settings(
    libraryDependencies += libs.hedgehogCore.value
  )
  .dependsOn(runtime % props.IncludeTest)

lazy val testkitJs     = testkit.js.settings(jsSettings)
lazy val testkitNative = testkit.native.settings(nativeSettings)

/* Runs the effects of an app with `IO` directly on the `IORuntime` of cats-effect. Only this library of gpui4s depends on
 * cats-effect.
 */
lazy val catsEffect3 = module("cats-effect3", crossProject(JSPlatform, NativePlatform))
  .settings(
    libraryDependencies += libs.catsEffect.value
  )
  .dependsOn(runtime % props.IncludeTest, testkit % "test->compile;test->test")

lazy val catsEffect3Js     = catsEffect3.js.settings(jsSettings)
lazy val catsEffect3Native = catsEffect3.native.settings(nativeSettings)

/* The headless tests of the `native/` backend: they link with the Rust shim in `rust/`, and they need no display.
 * It is not published. Its tests need Cargo and full Xcode with the Metal Toolchain (see `ShimBuild`).
 * They are not in `gpui4s-runtime`, because the tests of that module must need no Cargo.
 */
lazy val testRuntime = testModule("runtime", crossProject(NativePlatform))
  .settings(noPublish)
  .dependsOn(testkit % props.IncludeTest, catsEffect3 % Test)

lazy val testRuntimeNative = testRuntime
  .native
  .settings(nativeSettings)
  .configure(ShimBuild.useCargo)

/* The counter example. It is not published.
 * `sbt counterNative/run` opens a real window. It needs what `testRuntime` needs.
 * `sbt counterJS/webPage` makes the page for a browser. It needs what `ShimWebBuild` needs, and the tests do not.
 */
lazy val counter = exampleModule("counter", crossProject(JSPlatform, NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime)

lazy val counterJs = counter
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.pageSettings)

lazy val counterNative = counter
  .native
  .settings(nativeSettings)
  .configure(ShimBuild.useCargo)
  .dependsOn(testRuntimeNative % "test->test")

/* An example with slow work: on another thread on the desktop, and with timers in a browser.
 * `sbt effectsNative/run` and `sbt effectsJS/webPage` work as for the counter.
 */
lazy val effects = exampleModule("effects", crossProject(JSPlatform, NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime)

lazy val effectsJs = effects
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.pageSettings)

lazy val effectsNative = effects
  .native
  .settings(nativeSettings)
  .configure(ShimBuild.useCargo)
  .dependsOn(testRuntimeNative % "test->test")

/* An example with a list that scrolls, styles for the mouse and mouse events.
 * `sbt todoNative/run` and `sbt todoJS/webPage` work as for the counter.
 */
lazy val todo = exampleModule("todo", crossProject(JSPlatform, NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime)

lazy val todoJs = todo
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.pageSettings)

lazy val todoNative = todo
  .native
  .settings(nativeSettings)
  .configure(ShimBuild.useCargo)
  .dependsOn(testRuntimeNative % "test->test")

/* An example with a virtual list of 100000 rows, actions and key bindings.
 * `sbt peopleNative/run` and `sbt peopleJS/webPage` work as for the counter.
 */
lazy val people = exampleModule("people", crossProject(JSPlatform, NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime)

lazy val peopleJs = people
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.pageSettings)

lazy val peopleNative = people
  .native
  .settings(nativeSettings)
  .configure(ShimBuild.useCargo)
  .dependsOn(testRuntimeNative % "test->test")

/* An example with drag and drop, menus, tooltips, a transition and a canvas.
 * `sbt boardNative/run` and `sbt boardJS/webPage` work as for the counter.
 */
lazy val board = exampleModule("board", crossProject(JSPlatform, NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime)

lazy val boardJs = board
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.pageSettings)

lazy val boardNative = board
  .native
  .settings(nativeSettings)
  .configure(ShimBuild.useCargo)
  .dependsOn(testRuntimeNative % "test->test")

/* An example with file dialogs, menus of the platform and files that a person drags in from another app.
 * `sbt filesNative/run` and `sbt filesJS/webPage` work as for the counter. A browser has no menus.
 */
lazy val files = exampleModule("files", crossProject(JSPlatform, NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime)

lazy val filesJs = files
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.pageSettings)

lazy val filesNative = files
  .native
  .settings(nativeSettings)
  .configure(ShimBuild.useCargo)
  .dependsOn(testRuntimeNative % "test->test")

/* An example with more windows: each open note has its own window. A browser has only 1 window.
 * `sbt notesNative/run` and `sbt notesJS/webPage` work as for the counter.
 */
lazy val notes = exampleModule("notes", crossProject(JSPlatform, NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime)

lazy val notesJs = notes
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.pageSettings)

lazy val notesNative = notes
  .native
  .settings(nativeSettings)
  .configure(ShimBuild.useCargo)
  .dependsOn(testRuntimeNative % "test->test")

/* The browser test of the `js/` backend and of the examples, with an app that only the test uses. It is not published.
 * `sbt testBrowser` runs it for both outputs of Scala.js.
 */
lazy val webTest = testModule("web", crossProject(JSPlatform))
  .settings(noPublish)
  .dependsOn(runtime, catsEffect3)

lazy val webTestJs = webTest
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.pageSettings)
  .settings(
    ShimWebBuild.browserTestSettings(
      List("counterJS", "effectsJS", "todoJS", "peopleJS", "boardJS", "filesJS", "notesJS", "webTestJS")
    )
  )
  .settings(Compile / mainClass := "gpui4s.web.test.WebTestMain".some)

/* Measures `view`, the diff and the encoder. It is not published, and it needs no Cargo.
 * `benchmarkNative/run` and `benchmarkJS/run` print the results. The tests link in the normal mode.
 */
lazy val benchmark = module("benchmark", crossProject(JSPlatform, NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime)

lazy val benchmarkJs = benchmark
  .js
  .settings(jsSettings)
  .settings(
    scalaJSUseMainModuleInitializer := true,
    Compile / scalaJSStage := FullOptStage,
  )

lazy val benchmarkNative = benchmark
  .native
  .settings(nativeSettings)
  .settings(
    // Multithreading is on, as in an app with the shim.
    nativeConfig ~= (_.withMultithreading(true)),
    Compile / nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.releaseFull)),
  )

/* The sbt plugin that links a desktop app with the Rust shim. `project/plugins.sbt` compiles its source too.
 *
 * `scripted` builds the app in `src/sbt-test` outside this repository. It proves that an app needs no Rust toolchain,
 * so it fails when `cargo` is on the `PATH`. Publish first, with Cargo, and then start sbt again with another `PATH`:
 * {{{
 * sbt --server --batch "-Dsbt.ivy.home=$PWD/target/ivy-home" publishDesktop
 * PATH="$(dirname "$(command -v java)"):/usr/bin:/bin" "$(command -v sbt)" --server --batch "-Dsbt.ivy.home=$PWD/target/ivy-home" sbtGpui4s/scripted
 * }}}
 */
lazy val sbtGpui4s = (project in file("modules/sbt-gpui4s"))
  .enablePlugins(SbtPlugin)
  .settings(sharedSettings("sbt-gpui4s"))
  .settings(
    // sbt loads a plugin with its own Scala version.
    scalaVersion := props.SbtPluginScalaVersion,
    addSbtPlugin("org.scala-native" % "sbt-scala-native" % nativeVersion),
    ScriptedBuild.settings,
  )

/* The prebuilt library of the Rust shim for macOS arm64. It has no Scala code. Only its `packageBin` runs Cargo. */
lazy val shimMacosArm64 = (project in file("modules/gpui4s-shim-macos-arm64"))
  .settings(
    name := "gpui4s-shim-macos-arm64",
    licenses := props.licenses,
  )
  .settings(ShimBuild.prebuiltSettings(gpui4s.sbtplugin.HostPlatform.MacOsArm64))
