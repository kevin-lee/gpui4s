import org.scalajs.linker.interface.{ESVersion, ModuleKind, OutputPatterns}
import org.scalajs.sbtplugin.ScalaJSPlugin.autoImport.scalaJSLinkerConfig
import sbt.*
import sbt.Keys.*
import sbt.util.Digest
import sbtcrossproject.CrossProject
import scalafix.sbt.ScalafixPlugin.autoImport.*
import scoverage.ScoverageKeys.*
import wartremover.WartRemover.autoImport.*
import devoops.DevOopsGitHubPlugin.autoImport.findRepoOrgAndName

/** @author Kevin Lee
  */
object ProjectInfo {

  object props {
    val ScalaVersion = "3.3.7"

    /** The Scala version of sbt 2.1.4. */
    val SbtPluginScalaVersion = "3.9.0"

    val Org     = "io.kevinlee"
    val OrgName = "Kevin's Code"

    private val gitHubRepo = findRepoOrgAndName

    val GitHubUsername = gitHubRepo.fold("kevin-lee")(_.orgToString)
    val RepoName       = gitHubRepo.fold("gpui4s")(_.nameToString)

    val ProjectName = "gpui4s"

    val ProjectVersion = "0.1.0-SNAPSHOT"

    val licenses = List(License.MIT)

    val Refined4sVersion = "1.21.0"

    val ExtrasVersion = "0.57.0"

    val EffectieVersion = "2.5.0"

    val HedgehogVersion = "0.16.0"

    /* munit 1.3.4 to 1.3.7 were built with Scala 3.3.8.
     * They put the Scala 3.3.8 standard library on the Test classpath, and sbt gives no warning.
     * On Scala Native, that standard library was built with Scala Native 0.5.12.
     * 1.3.3 is the newest release that was built with Scala 3.3.7.
     */
    val MunitVersion = "1.3.3"

    val CatsVersion = "2.13.0"

    val CatsEffectVersion = "3.7.2"

    val KittensVersion = "3.5.0"

    val IncludeTest: String = "compile->compile;test->test"
  }

  /** When it is `true`, the Scala.js projects link to the WebAssembly output.
    * When it is `false`, they link to the JavaScript output.
    * The `testWasm` command alias in `build.sbt` sets it.
    */
  lazy val scalaJsUseWebAssembly =
    settingKey[Boolean]("Link the Scala.js projects to the WebAssembly output when it is true")

  object libs {

    lazy val refined4sAll = Def.setting(
      List(
        "io.kevinlee" %% "refined4s-core" % props.Refined4sVersion,
        "io.kevinlee" %% "refined4s-cats" % props.Refined4sVersion,
      )
    )

    lazy val extrasAll = Def.setting(
      List(
        "io.kevinlee" %% "extras-core" % props.ExtrasVersion,
        "io.kevinlee" %% "extras-cats" % props.ExtrasVersion,
      )
    )

    lazy val effectieAll = Def.setting(
      List(
        "io.kevinlee" %% "effectie-core"   % props.EffectieVersion,
        "io.kevinlee" %% "effectie-syntax" % props.EffectieVersion,
      )
    )

    lazy val cats = Def.setting(
      "org.typelevel" %% "cats-core" % props.CatsVersion,
    )

    lazy val catsEffect = Def.setting(
      "org.typelevel" %% "cats-effect" % props.CatsEffectVersion
    )

    lazy val kittens = Def.setting(
      "org.typelevel" %% "kittens" % props.KittensVersion
    )

    lazy val hedgehogCore = Def.setting(
      "qa.hedgehog" %% "hedgehog-core" % props.HedgehogVersion
    )

    object tests {
      lazy val hedgehog = Def.setting(
        List(
          "qa.hedgehog" %% "hedgehog-core"   % props.HedgehogVersion % Test,
          "qa.hedgehog" %% "hedgehog-runner" % props.HedgehogVersion % Test,
          "qa.hedgehog" %% "hedgehog-sbt"    % props.HedgehogVersion % Test,
        )
      )

      lazy val munit = Def.setting(
        List(
          "org.scalameta" %% "munit" % props.MunitVersion % Test
        )
      )

      lazy val catsEffect = Def.setting(
        List(
          "org.typelevel" %% "cats-effect"           % props.CatsEffectVersion % Test,
          "io.kevinlee"   %% "effectie-cats-effect3" % props.EffectieVersion   % Test,
        )
      )
    }

  }

  // format: off
  def prefixedProjectName(name: String) = s"${props.RepoName}${if (name.isEmpty) "" else s"-$name"}"
  // format: on

  ////

  def module(projectName: String, crossProject: CrossProject.Builder): CrossProject = {
    val names          = projectName.split("/")
    val theProjectName = names.last
    val prefixedName   = prefixedProjectName(theProjectName)
    val location       = (names.init :+ prefixedName).toList
    commonModule(prefixedName, "modules" :: location, crossProject)
  }

  /** An example app in `examples/`. */
  def exampleModule(projectName: String, crossProject: CrossProject.Builder): CrossProject = {
    val prefixedName = prefixedProjectName(s"example-$projectName")
    commonModule(prefixedName, List("examples", prefixedName), crossProject)
  }

  def testModule(projectName: String, crossProject: CrossProject.Builder): CrossProject = {

    val names          = projectName.split("/")
    val theProjectName = names.last

    val prefixedName = s"test-${prefixedProjectName(theProjectName)}"
    val location     = (names.init :+ prefixedName).toList

    commonModule(prefixedName, "modules" :: location, crossProject)
  }

  def commonModule(prefixedName: String, path: List[String], crossProject: CrossProject.Builder): CrossProject = {
    val modulePath = file(path.mkString("/"))
    List(
      modulePath / "shared" / "src" / "main" / "scala",
      modulePath / "shared" / "src" / "test" / "scala",
    ).foreach(IO.createDirectory)
    crossProject
      .in(modulePath)
      .settings(sharedSettings(prefixedName))
  }

  /** The settings of each module, also of one that runs on the JVM, such as the sbt plugin. */
  def sharedSettings(moduleName: String): Seq[Def.Setting[?]] = List(
    name := moduleName,
    fork := true,
    semanticdbEnabled := true,
    scalafixConfig := ((ThisBuild / baseDirectory).value / ".scalafix-scala3.conf").some,
    scalacOptions ++= List("-no-indent", "-explain"),
    //      scalacOptions ~= (ops => ops.filter(_ != "UTF-8")),
    libraryDependencies ++= libs.tests.hedgehog.value,
    wartremoverErrors ++= Warts.allBut(Wart.Any, Wart.Nothing, Wart.ImplicitConversion, Wart.ImplicitParameter),
    Compile / console / scalacOptions :=
      (console / scalacOptions)
        .value
        .filterNot(option => option.contains("wartremover") || option.contains("import")),
    Test / console / scalacOptions :=
      (console / scalacOptions)
        .value
        .filterNot(option => option.contains("wartremover") || option.contains("import")),
    /* } WartRemover and scalacOptions */
    licenses := props.licenses,

    //      scalacOptions ~= (_.filterNot(_.startsWith("-language"))),
    //      scalacOptions ++= List(
    //        "-language:dynamics",
    //        "-language:existentials",
    //        "-language:higherKinds",
    //        "-language:reflectiveCalls",
    //        "-language:experimental.macros",
    //        "-language:implicitConversions",
    //      ),
  )

  /** The tests of the Scala.js projects run on Node.js.
    * Node.js loads a file as an ECMAScript module when its extension is `.mjs`.
    */
  lazy val jsSettings: SettingsDefinition = List(
    Test / fork := false,
    coverageEnabled := false,
    scalaJSLinkerConfig := {
      val useWebAssembly = (ThisBuild / scalaJsUseWebAssembly).value
      val config         = scalaJSLinkerConfig
        .value
        .withModuleKind(ModuleKind.ESModule)
        .withOutputPatterns(OutputPatterns.fromJSFile("%s.mjs"))
      if (useWebAssembly)
        config.withESFeatures(_.withESVersion(ESVersion.ES2022).withUseWebAssembly(true))
      else
        config
    },
    /* sbt 2 does not run a test again when the cache has a successful result for it.
     * The cache key does not have the Scala.js linker settings.
     * So add the selected output to the key, or a run on one output takes the results of the other output.
     */
    Test / extraTestDigests += {
      val useWebAssembly = (ThisBuild / scalaJsUseWebAssembly).value
      Digest.sha256Hash(s"scalaJsUseWebAssembly=$useWebAssembly".getBytes("UTF-8"))
    },
  )

  lazy val nativeSettings: SettingsDefinition = List(
    Test / fork := false,
    coverageEnabled := false,
  )

}
