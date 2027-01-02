package gpui4s.sbtplugin

import gpui4s.sbtplugin.HostPlatform.{Arch, Os}
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2027-01-02
  */
object HostPlatformSpec extends Properties {

  override def tests: List[Test] = List(
    example("the names of Java give the platform", testKnownNames),
    property("an unknown name stays as it is", testUnknownNames),
    example("only macOS arm64 has a prebuilt library", testPrebuilt),
    example("Cargo can build the library only on macOS", testCargo),
  )

  def testKnownNames: Result = {
    val names = List(
      ("Mac OS X", "aarch64", "macOS arm64"),
      ("Mac OS X", "x86_64", "macOS x86_64"),
      ("Linux", "amd64", "Linux x86_64"),
      ("Linux", "aarch64", "Linux arm64"),
      ("Windows 11", "amd64", "Windows x86_64"),
    )
    Result.all(names.map {
      case (osName, osArch, expected) => HostPlatform.fromJvm(osName, osArch).render ==== expected
    })
  }

  def testUnknownNames: Property =
    for {
      name <- Gen.string(Gen.alpha, Range.linear(1, 20)).map(name => s"?$name").log("name")
      platform = HostPlatform.fromJvm(name, name)
    } yield Result.all(
      List(
        platform ==== HostPlatform(Os.Other(name), Arch.Other(name)),
        platform.render ==== s"$name $name",
        platform.prebuiltArtifactName ==== None,
        platform.canUseCargo ==== false,
      )
    )

  def testPrebuilt: Result = {
    val platforms = for {
      os   <- List(Os.MacOs, Os.Linux, Os.Windows)
      arch <- List(Arch.Arm64, Arch.X8664)
    } yield HostPlatform(os, arch)
    platforms.flatMap(platform => platform.prebuiltArtifactName.map(name => platform.render -> name)) ====
      List("macOS arm64" -> "gpui4s-shim-macos-arm64")
  }

  def testCargo: Result =
    List(Os.MacOs, Os.Linux, Os.Windows).map(os => HostPlatform(os, Arch.X8664).canUseCargo) ====
      List(true, false, false)

}
