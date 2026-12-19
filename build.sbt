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
  .dependsOn(core)

lazy val protocolJs     = protocol.js.settings(jsSettings)
lazy val protocolNative = protocol.native.settings(nativeSettings)

lazy val runtime = module("runtime", crossProject(JSPlatform, NativePlatform))
  .settings(
    libraryDependencies ++=
      libs.effectieAll.value ++
        libs.tests.munit.value ++
        libs.tests.catsEffect.value
  )
  .dependsOn(protocol)

lazy val runtimeJs     = runtime.js.settings(jsSettings)
lazy val runtimeNative = runtime.native.settings(nativeSettings)

lazy val testkit = module("testkit", crossProject(JSPlatform, NativePlatform))
  .settings(
    libraryDependencies += libs.hedgehogCore.value
  )
  .dependsOn(runtime)

lazy val testkitJs     = testkit.js.settings(jsSettings)
lazy val testkitNative = testkit.native.settings(nativeSettings)
