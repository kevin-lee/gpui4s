package gpui4s.sbtplugin

import sbt.*
import sbt.Keys.*

import scala.scalanative.sbtplugin.ScalaNativePlugin
import scala.scalanative.sbtplugin.ScalaNativePlugin.autoImport.nativeConfig

/** Links a desktop app with the Rust shim of gpui4s. The app needs no Rust toolchain.
  *
  * {{{
  * lazy val app = (project in file("."))
  *   .enablePlugins(Gpui4sPlugin)
  *   .settings(libraryDependencies += "io.kevinlee" %% "gpui4s-runtime" % gpui4sVersion.value)
  * }}}
  *
  * A library that uses gpui4s does not need the plugin. Only a project that links a program does.
  *
  * @author Kevin Lee
  * @since 2027-01-02
  */
object Gpui4sPlugin extends AutoPlugin {

  override def requires: Plugins = ScalaNativePlugin

  object autoImport {

    type ShimSource = gpui4s.sbtplugin.ShimSource
    val ShimSource: gpui4s.sbtplugin.ShimSource.type = gpui4s.sbtplugin.ShimSource

    type CargoProfile = gpui4s.sbtplugin.CargoProfile
    val CargoProfile: gpui4s.sbtplugin.CargoProfile.type = gpui4s.sbtplugin.CargoProfile

    lazy val gpui4sVersion =
      settingKey[String]("The version of gpui4s. It is the version of the plugin")

    lazy val gpui4sPlatform =
      settingKey[HostPlatform]("The platform that the app is built for. It is the platform of this machine")

    lazy val gpui4sShimSource =
      settingKey[ShimSource]("Where the library of the Rust shim comes from: prebuilt, or a build with Cargo")

    lazy val gpui4sShimJar =
      taskKey[File]("The jar with the prebuilt library of the Rust shim")

    lazy val gpui4sShimLibrary =
      taskKey[ShimLibrary]("The static library of the Rust shim, with its linking options")
  }

  import autoImport.*

  private val Organization = "io.kevinlee"

  /** The library is not on the class path of the app, so it has its own configuration. */
  private val ShimConfiguration = Configurations.config("gpui4s-shim").hide

  /** The `nativeConfig` of the project, without the changes of a configuration.
    * `Test` extends `Compile`. If `Test / nativeConfig` started from its own earlier value,
    * it would get the library of `Compile` too, and the link would have each symbol 2 times.
    */
  private val projectNativeConfig = Scope(This, Zero, Zero, Zero) / nativeConfig

  override def projectSettings: Seq[Setting[?]] =
    List(
      gpui4sVersion := Option(getClass.getPackage.getImplementationVersion)
        .getOrElse(sys.error("The jar of sbt-gpui4s has no version, so set `gpui4sVersion`")),
      gpui4sPlatform := HostPlatform.fromJvm(sys.props.getOrElse("os.name", ""), sys.props.getOrElse("os.arch", "")),
      gpui4sShimSource := ShimSource.prebuilt,
      ivyConfigurations += ShimConfiguration,
      libraryDependencies ++= (gpui4sShimSource.value match {
        case ShimSource.Prebuilt =>
          gpui4sPlatform
            .value
            .prebuiltArtifactName
            .map(name => Organization % name % gpui4sVersion.value % ShimConfiguration)
            .toList
        case ShimSource.Cargo(_, _, _) => Nil
      }),
      gpui4sShimJar := Def.uncached {
        val version = gpui4sVersion.value
        val report  = update.value
        orFail(
          for {
            name <- gpui4sPlatform
                      .value
                      .prebuiltArtifactName
                      .toRight(ShimError.NoPrebuiltLibrary(gpui4sPlatform.value, version))
            jar  <-
              report
                .select(configurationFilter(ShimConfiguration.name), moduleFilter(Organization, name), artifactFilter())
                .headOption
                .toRight(ShimError.ArtifactNotResolved(name, version))
          } yield jar
        )
      },
    ) ++ inConfig(Compile)(linkSettings) ++ inConfig(Test)(linkSettings)

  private lazy val linkSettings: Seq[Setting[?]] = List(
    // Not cached by sbt: Cargo decides if its library is up to date, and a snapshot can change below the same name.
    gpui4sShimLibrary := Def.uncached {
      Def.taskDyn {
        gpui4sShimSource.value match {
          case ShimSource.Prebuilt =>
            Def.task {
              orFail(PrebuiltShim.unpack(gpui4sShimJar.value, target.value / "gpui4s-shim"))
            }
          case ShimSource.Cargo(rustDir, profile, features) =>
            Def.task {
              val log = streams.value.log
              orFail(CargoBuild(rustDir, profile, features, rustFlags = Nil).run(line => log.info(line)))
            }
        }
      }.value
    },
    nativeConfig := Def.uncached {
      val library = gpui4sShimLibrary.value
      projectNativeConfig
        .value
        // An app can run Scala code on a second thread while the main thread is inside the shim.
        .withMultithreading(true)
        .withLinkingOptions(_ ++ (library.file.getAbsolutePath :: library.linkingOptions))
        /* sbt 2 caches the result of `nativeLink` by the value of `nativeConfig`, and Scala Native skips the link
         * when the configuration and the class path did not change. Both do not look at the content of a library.
         * This property changes when the library changes, so that a new library causes a new link.
         * No Scala code reads it.
         */
        .withLinktimeProperties(_ + ("gpui4s.shim.library" -> library.identity))
    },
  )

  /** A task of sbt fails with an exception. sbt prints this one with no stack trace. */
  @SuppressWarnings(Array("org.wartremover.warts.Throw"))
  private def orFail[A](result: Either[ShimError, A]): A =
    result.fold(error => throw new MessageOnlyException(error.render), identity) // scalafix:ok DisableSyntax.throw

}
