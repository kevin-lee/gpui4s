package gpui4s.probe

import gpui4s.runtime.ShimC

/** It is in the package `gpui4s`, because an app cannot call the functions of the library directly. */
object Probe {
  def main(args: Array[String]): Unit = println(ShimC.protocolVersion().toString)
}
