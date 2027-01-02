package gpui4s.sbtplugin

import gpui4s.sbtplugin.HostPlatform.{Arch, Os}
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2027-01-02
  */
object ShimErrorSpec extends Properties {

  override def tests: List[Test] = List(
    example("a Mac with no prebuilt library gets the setting for Cargo", testMac),
    example("another system gets no setting that cannot help", testLinux),
  )

  def testMac: Result = {
    val message = ShimError.NoPrebuiltLibrary(HostPlatform(Os.MacOs, Arch.X8664), "1.2.3").render
    Result.all(
      List("gpui4s 1.2.3", "macOS x86_64", "macOS arm64", "gpui4sShimSource := ShimSource.cargo(file(")
        .map(text => Result.assert(message.contains(text)).log(s"`$text` is not in: $message"))
    )
  }

  def testLinux: Result = {
    val message = ShimError.NoPrebuiltLibrary(HostPlatform(Os.Linux, Arch.X8664), "1.2.3").render
    Result.all(
      List(
        Result.assert(message.contains("Linux x86_64")).log(message),
        Result.assert(message.contains("does not support Linux yet")).log(message),
        Result.diff(message, "gpui4sShimSource")((text, part) => !text.contains(part)),
      )
    )
  }

}
