import sbt.*
import sbt.Keys.*
import sbt.ScriptedPlugin.autoImport.*

/** The settings of the scripted tests: they build the apps in `src/sbt-test` with the published artifacts only.
  *
  * @author Kevin Lee
  * @since 2027-01-02
  */
object ScriptedBuild {

  private val IvyHomeOption = "sbt.ivy.home"

  lazy val settings: Seq[Def.Setting[?]] = List(
    /* By default, sbt publishes the plugin here. This build does it in an earlier run with `publishDesktop`, because
     * that run needs Cargo, and this one must have no Cargo.
     */
    scriptedDependencies := Def.uncached {
      val _ = ivyHome
    },
    scriptedBufferLog := false,
    scriptedLaunchOpts ++= List(
      "-Xmx2G",
      "-Xss4M",
      s"-Dplugin.version=${version.value}",
    ) ++ sys.props.get(IvyHomeOption).map(folder => s"-D$IvyHomeOption=$folder").toList,
  )

  /** Without the option, the test would use `~/.ivy2/local`, and an old file there could hide an error. */
  private def ivyHome: String =
    sys
      .props
      .getOrElse(
        IvyHomeOption,
        sys.error(
          s"Start sbt with -D$IvyHomeOption=<folder>, the same folder as for `publishDesktop` (see `build.sbt`)"
        ),
      )

}
