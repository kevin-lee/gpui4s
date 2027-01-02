package gpui4s.sbtplugin

import java.io.File

/** The static library of the shim, the options that link it, and a text that changes when the library changes.
  *
  * @author Kevin Lee
  * @since 2027-01-02
  */
final case class ShimLibrary(file: File, linkingOptions: List[String], identity: String)
object ShimLibrary {

  val FileName: String = "libgpui4s_shim_c.a"
}
