package gpui4s.sbtplugin

import java.io.File

/** Why an app gets no library to link.
  *
  * @author Kevin Lee
  * @since 2027-01-02
  */
enum ShimError {
  case NoPrebuiltLibrary(platform: HostPlatform, version: String)
  case ArtifactNotResolved(artifactName: String, version: String)
  case BrokenArtifact(jar: File, reason: String)
  case NoCargoWorkspace(rustDir: File)
  case CargoNotStarted(command: List[String], reason: String)
  case CargoFailed(command: List[String], exitCode: Int)
  case NoLinkingOptions(command: List[String])
  case NoLibraryFile(file: File)
}
object ShimError {
  extension (error: ShimError) {
    def render: String = error match {
      case ShimError.NoPrebuiltLibrary(platform, version) =>
        val reason = s"gpui4s $version has no prebuilt library for ${platform.render} yet, so this app cannot link. " +
          s"It has one for ${HostPlatform.MacOsArm64.render}."
        if (platform.canUseCargo) {
          s"$reason To build the library with Cargo, get the source of gpui4s $version from " +
            "https://github.com/kevin-lee/gpui4s and add this setting to the project: " +
            """gpui4sShimSource := ShimSource.cargo(file("<folder of gpui4s>/rust"))"""
        } else {
          s"$reason The source of the library does not support ${platform.os.render} yet, so Cargo cannot build it."
        }

      case ShimError.ArtifactNotResolved(artifactName, version) =>
        s"sbt did not resolve $artifactName $version. The plugin adds it to `libraryDependencies`, so keep that value " +
          "with `+=` or `++=`. When only a configuration has `ShimSource.Prebuilt`, set it for the whole project."

      case ShimError.BrokenArtifact(jar, reason) =>
        s"The prebuilt library in $jar is not valid: $reason"

      case ShimError.NoCargoWorkspace(rustDir) =>
        s"$rustDir has no Cargo.toml. `gpui4sShimSource` needs the folder `rust` of a checkout of gpui4s."

      case ShimError.CargoNotStarted(command, reason) =>
        s"Cargo did not start ($reason). Is it on the PATH of sbt? ${command.mkString(" ")}"

      case ShimError.CargoFailed(command, exitCode) =>
        s"Cargo failed with the exit code ${exitCode.toString}: ${command.mkString(" ")}"

      case ShimError.NoLinkingOptions(command) =>
        s"Cargo did not print `${CargoBuild.NativeStaticLibsMarker}`: ${command.mkString(" ")}"

      case ShimError.NoLibraryFile(file) =>
        s"Cargo did not make the static library: $file"
    }
  }
}
