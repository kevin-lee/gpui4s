import gpui4s.sbtplugin.*
import gpui4s.sbtplugin.Gpui4sPlugin.autoImport.*
import sbt.*
import sbt.Keys.*

/** Builds the Rust shim of this repository with the source of the sbt plugin, which `project/plugins.sbt` compiles too.
  *
  * Only a project that links an app or a headless test uses it. The libraries of gpui4s do not. It needs Cargo and full
  * Xcode with the Metal Toolchain.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
object ShimBuild {

  private val rustDir = Def.setting((LocalRootProject / baseDirectory).value / "rust")

  /** Links the programs of a project with a debug build of the shim.
    * `Compile` links the normal library. `Test` links the library with the `test-support` feature.
    */
  def useCargo(project: Project): Project =
    project
      .enablePlugins(Gpui4sPlugin)
      .settings(
        // The plugin is not in a jar here, so it does not know its version.
        gpui4sVersion := version.value,
        gpui4sShimSource := ShimSource.cargoWith(rustDir.value, CargoProfile.Dev, Nil),
        Test / gpui4sShimSource := ShimSource.cargoWith(rustDir.value, CargoProfile.Dev, List("test-support")),
      )

  /** Makes the jar with the prebuilt library of `platform`. Only `packageBin` and the publish tasks run Cargo.
    * The build of an optimized library takes some minutes.
    */
  def prebuiltSettings(platform: HostPlatform): Seq[Def.Setting[?]] = List(
    crossPaths := false,
    autoScalaLibrary := false,
    Compile / packageBin / mappings := Def.uncached {
      val converter = fileConverter.value
      val log       = streams.value.log
      val host      = HostPlatform.fromJvm(sys.props.getOrElse("os.name", ""), sys.props.getOrElse("os.arch", ""))
      if (host != platform)
        sys.error(s"The library for ${platform.render} needs a machine with that platform. This one is ${host.render}.")

      val cargoHome = sys.env.get("CARGO_HOME").fold(Path.userHome / ".cargo")(file)
      val library   = CargoBuild(
        rustDir = rustDir.value,
        profile = CargoProfile.Prebuilt,
        features = Nil,
        rustFlags = List(CargoBuild.hideCargoHome(cargoHome)),
      ).run(line => log.info(line)).fold(error => sys.error(error.render), identity)

      val properties = target.value / "gpui4s-shim" / "shim.properties"
      IO.write(properties, PrebuiltShim.renderProperties(library.linkingOptions))
      List(
        converter.toVirtualFile(library.file.toPath) -> PrebuiltShim.LibraryPath,
        converter.toVirtualFile(properties.toPath)   -> PrebuiltShim.PropertiesPath,
      )
    },
  )

}
