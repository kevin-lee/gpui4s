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
    "spikeWebJS/test",
    "set ThisBuild / ProjectInfo.scalaJsUseWebAssembly := false",
  ).mkString("; ", "; ", ""),
)

/* Runs the browser test of the web spike for the JavaScript output and for the WebAssembly output.
 * It needs the installed Chrome, Node.js 22 or later, Cargo and `wasm-bindgen` (see `ShimWebBuild`).
 * When a test fails, `scalaJsUseWebAssembly` can stay `true`, as for `testWasm`.
 */
addCommandAlias(
  "testBrowser",
  List(
    "spikeWebJS/spikeWebBrowserTest",
    "set ThisBuild / ProjectInfo.scalaJsUseWebAssembly := true",
    "spikeWebJS/spikeWebBrowserTest",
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
    counterNative,
    effectsNative,
    spikeWebJs,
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
  .settings(ShimBuild.settings)

/* The counter example. `sbt counterNative/run` opens a real window. It is not published, and it needs what
 * `testRuntime` needs. Step 7 of the design adds the browser.
 */
lazy val counter = exampleModule("counter", crossProject(NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime, testRuntime % "test->test")

lazy val counterNative = counter
  .native
  .settings(nativeSettings)
  .settings(ShimBuild.settings)

/* An example with slow work on another thread. `sbt effectsNative/run` opens a real window. It is not published, and it
 * needs what `testRuntime` needs.
 */
lazy val effects = exampleModule("effects", crossProject(NativePlatform))
  .settings(noPublish)
  .dependsOn(runtime, testRuntime % "test->test")

lazy val effectsNative = effects
  .native
  .settings(nativeSettings)
  .settings(ShimBuild.settings)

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

/* The web spike of step 2 of the design: a Scala.js `main` that calls the Rust shim in a browser.
 * It is not published. Its unit tests need no Cargo. Its page and its browser test do (see `ShimWebBuild`).
 */
lazy val spikeWeb = module("spike-web", crossProject(JSPlatform))
  .settings(noPublish)
  .settings(
    libraryDependencies += libs.cats.value
  )

lazy val spikeWebJs = spikeWeb
  .js
  .settings(jsSettings)
  .settings(ShimWebBuild.settings)
