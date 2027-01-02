package gpui4s.sbtplugin

import java.io.File

/** Where the static library of the Rust shim comes from.
  *
  * @author Kevin Lee
  * @since 2027-01-02
  */
enum ShimSource {

  /** The prebuilt library of the same version as the plugin. It needs no Rust toolchain. */
  case Prebuilt

  /** Builds the library with Cargo. `rustDir` is the folder `rust` of a checkout of gpui4s.
    * It needs Cargo and full Xcode with the Metal Toolchain.
    */
  case Cargo(rustDir: File, profile: CargoProfile, features: List[String])
}
object ShimSource {
  def prebuilt: ShimSource = ShimSource.Prebuilt

  /** An optimized build with Cargo, for an app. */
  def cargo(rustDir: File): ShimSource = ShimSource.Cargo(rustDir, CargoProfile.Release, Nil)

  def cargoWith(rustDir: File, profile: CargoProfile, features: List[String]): ShimSource =
    ShimSource.Cargo(rustDir, profile, features)
}

/** A profile of `rust/Cargo.toml`. */
enum CargoProfile {
  case Dev
  case Release

  /** The profile of the library that gpui4s publishes. */
  case Prebuilt
}
object CargoProfile {
  extension (profile: CargoProfile) {
    def profileName: String = profile match {
      case CargoProfile.Dev => "dev"
      case CargoProfile.Release => "release"
      case CargoProfile.Prebuilt => "prebuilt"
    }

    /** The folder below the target folder of Cargo. Only `dev` has another name there. */
    def folderName: String = profile match {
      case CargoProfile.Dev => "debug"
      case CargoProfile.Release | CargoProfile.Prebuilt => profileName
    }
  }
}
