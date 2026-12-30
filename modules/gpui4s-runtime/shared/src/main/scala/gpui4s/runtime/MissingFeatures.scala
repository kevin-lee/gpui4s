package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.{DragType, Menu, PlatformFeature}
import gpui4s.protocol.Command

/** What an app gets for a feature that its platform does not have, and that no command can answer.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
private[gpui4s] object MissingFeatures {

  /** @param reported the features that the app knows about
    * @param commands the commands for the backend
    */
  final case class Adapted(reported: Set[PlatformFeature], commands: List[Command], errors: List[RuntimeError])

  /** Reports each missing feature one time, when a command first uses it. The standard menus are no use of the menus,
    * because each app has them.
    */
  def adapt(
    missing: Set[PlatformFeature],
    reported: Set[PlatformFeature],
    commands: List[Command],
  ): Adapted =
    if (missing.isEmpty) {
      Adapted(reported, commands, List.empty)
    } else {
      val used = commands.flatMap(featureOf).distinct.filter(missing.contains).filterNot(reported.contains)
      val kept =
        if (missing.contains(PlatformFeature.Menus))
          commands.filter {
            case Command.SetMenus(_) => false
            case _ => true
          }
        else commands
      Adapted(reported ++ used, kept, used.map(RuntimeError.NotSupported(_)))
    }

  private def featureOf(command: Command): Option[PlatformFeature] = command match {
    case Command.SetMenus(menus) => Option.when(menus.nonEmpty && menus =!= Menu.standard)(PlatformFeature.Menus)
    case Command.SetDragDrop(_, _, drops) =>
      Option.when(drops.contains_(DragType.files.name))(PlatformFeature.OutsideFiles)
    case _ => none
  }

}
