package board

import cats.Id
import gpui4s.ui.*

/** The board, with the same source for the desktop and for a browser. `sbt boardNative/run` opens a real window, and
  * `sbt boardJS/webPage` makes a page and prints how to open it.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object BoardApp extends Gpui4sApp[Id, Board.Model, Board.Msg] {

  override def window: WindowOptions = WindowOptions("Board", 760.px, 600.px)

  override def program: Program[Id, Board.Model, Board.Msg] =
    Program(
      init = (Board.initial, Cmd.none),
      update = Board.update,
      view = Board.view,
      subscriptions = _ => Sub.none,
    )

}
