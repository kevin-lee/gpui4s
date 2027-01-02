package gpui4s.sbtplugin

import java.util.Locale

/** The operating system and the processor that the app is built for.
  *
  * @author Kevin Lee
  * @since 2027-01-02
  */
final case class HostPlatform(os: HostPlatform.Os, arch: HostPlatform.Arch)
object HostPlatform {

  enum Os {
    case MacOs
    case Linux
    case Windows
    case Other(name: String)
  }
  object Os {
    def fromJvm(osName: String): Os = osName.toLowerCase(Locale.ROOT) match {
      case name if name.startsWith("mac") => Os.MacOs
      case name if name.startsWith("linux") => Os.Linux
      case name if name.startsWith("windows") => Os.Windows
      case _ => Os.Other(osName)
    }

    extension (os: Os) {
      def render: String = os match {
        case Os.MacOs => "macOS"
        case Os.Linux => "Linux"
        case Os.Windows => "Windows"
        case Os.Other(name) => name
      }
    }
  }

  enum Arch {
    case Arm64
    case X8664
    case Other(name: String)
  }
  object Arch {
    def fromJvm(osArch: String): Arch = osArch.toLowerCase(Locale.ROOT) match {
      case "aarch64" | "arm64" => Arch.Arm64
      case "x86_64" | "amd64" => Arch.X8664
      case _ => Arch.Other(osArch)
    }

    extension (arch: Arch) {
      def render: String = arch match {
        case Arch.Arm64 => "arm64"
        case Arch.X8664 => "x86_64"
        case Arch.Other(name) => name
      }
    }
  }

  val MacOsArm64: HostPlatform = HostPlatform(Os.MacOs, Arch.Arm64)

  /** Reads the values of the system properties `os.name` and `os.arch`.
    *
    * A Java for x86_64 on a Mac with an Apple processor says `x86_64`. That is correct here, because clang, which it
    * starts, then also builds for x86_64.
    */
  def fromJvm(osName: String, osArch: String): HostPlatform =
    HostPlatform(Os.fromJvm(osName), Arch.fromJvm(osArch))

  extension (platform: HostPlatform) {

    def render: String = s"${platform.os.render} ${platform.arch.render}"

    /** The name of the artifact with the prebuilt library, when gpui4s has one for this platform. */
    def prebuiltArtifactName: Option[String] = (platform.os, platform.arch) match {
      case (Os.MacOs, Arch.Arm64) => Option("gpui4s-shim-macos-arm64")
      case (Os.MacOs, Arch.X8664 | Arch.Other(_)) => Option.empty
      case (Os.Linux | Os.Windows | Os.Other(_), _) => Option.empty
    }

    /** The Rust shim compiles only on macOS now, so Cargo cannot help on another system. */
    def canUseCargo: Boolean = platform.os match {
      case Os.MacOs => true
      case Os.Linux | Os.Windows | Os.Other(_) => false
    }
  }
}
