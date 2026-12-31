package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.{Menu, PlatformFeature}
import gpui4s.protocol.{Command, WindowId, WindowRole}

/** What an app gets for a feature that its platform does not have, and that no command can answer.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
private[gpui4s] object MissingFeatures {

  /** @param reported the features that the app knows about
    * @param commands the commands for the backend
    * @param refused  the extra windows that the platform cannot open
    */
  final case class Adapted(
    reported: Set[PlatformFeature],
    commands: List[Command],
    errors: List[RuntimeError],
    refused: List[WindowId],
  )

  /** Reports each missing feature one time, when a command first uses it. The standard menus are no use of the menus,
    * because each app has them.
    */
  def adapt(
    missing: Set[PlatformFeature],
    reported: Set[PlatformFeature],
    commands: List[Command],
  ): Adapted =
    if (missing.isEmpty) {
      Adapted(reported, commands, List.empty, List.empty)
    } else {
      val used           = commands.flatMap(featureOf).distinct.filter(missing.contains).filterNot(reported.contains)
      val hasNoMenus     = missing.contains(PlatformFeature.Menus)
      val hasOneWindow   = missing.contains(PlatformFeature.MoreWindows)
      val (kept, others) = commands.partition {
        case Command.SetMenus(_) => !hasNoMenus
        case Command.OpenWindow(id, _, _, _) => !(hasOneWindow && isExtra(id))
        case Command.CloseWindow(id) => !(hasOneWindow && isExtra(id))
        case Command.SetWindowTitle(id, _) => !(hasOneWindow && isExtra(id))
        case Command.BringWindowToFront(id) => !(hasOneWindow && isExtra(id))
        case _ => true
      }
      val refused        = others.collect { case Command.OpenWindow(id, _, _, _) => id }
      Adapted(reported ++ used, kept, used.map(RuntimeError.NotSupported(_)), refused)
    }

  private def featureOf(command: Command): Option[PlatformFeature] = command match {
    case Command.SetMenus(menus) => Option.when(menus.nonEmpty && menus =!= Menu.standard)(PlatformFeature.Menus)
    case Command.OpenWindow(_, WindowRole.Extra, _, _) => PlatformFeature.MoreWindows.some
    case _ => none
  }

  private def isExtra(id: WindowId): Boolean = id =!= Loop.MainWindow

}
