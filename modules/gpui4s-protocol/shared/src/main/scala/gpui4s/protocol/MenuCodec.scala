package gpui4s.protocol

import gpui4s.core.{Action, Menu, MenuItem}

/** The bytes of the menus of the platform.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
private[protocol] object MenuCodec {

  /** The first byte of a menu item. */
  private object ItemCode {
    val Separator: Int = 0
    val Call: Int      = 1
    val Standard: Int  = 2
    val Submenu: Int   = 3
  }

  /** The empty title and the empty list of items. */
  val MinMenuSize: Int = 8

  def write(writer: ByteWriter, menu: Menu): Unit = {
    writer.string(menu.title)
    writer.list(menu.items)(writeItem(writer, _))
  }

  private def writeItem(writer: ByteWriter, item: MenuItem): Unit = item match {
    case MenuItem.Separator => writer.u8(ItemCode.Separator)
    case MenuItem.Call(label, action, mark) =>
      writer.u8(ItemCode.Call)
      writer.string(label)
      writer.string(action.value)
      CodeTable.menuMark.write(writer, mark)
    case MenuItem.Standard(label, command) =>
      writer.u8(ItemCode.Standard)
      writer.string(label)
      CodeTable.menuCommand.write(writer, command)
    case MenuItem.Submenu(menu) =>
      writer.u8(ItemCode.Submenu)
      write(writer, menu)
  }

  val decoder: Decoder[Menu] = menu(0)

  /** @param level the number of menus around it. A menu at the last level knows no code for a submenu, so no batch can
    *              overflow the stack
    */
  private def menu(level: Int): Decoder[Menu] =
    for {
      title <- Decoder.string
      items <- Decoder.list(1)(item(level))
    } yield Menu(title, items)

  private def item(level: Int): Decoder[MenuItem] =
    for {
      at     <- Decoder.position
      code   <- Decoder.u8
      result <- code match {
                  case ItemCode.Separator => Decoder.pure(MenuItem.Separator)
                  case ItemCode.Call =>
                    for {
                      label  <- Decoder.string
                      action <- Decoder.string
                      mark   <- CodeTable.menuMark.decoder
                    } yield MenuItem.Call(label, Action(action), mark)
                  case ItemCode.Standard =>
                    for {
                      label   <- Decoder.string
                      command <- CodeTable.menuCommand.decoder
                    } yield MenuItem.Standard(label, command)
                  case ItemCode.Submenu if level < Menu.MaxLevels => menu(level + 1).map(MenuItem.Submenu(_))
                  case unknown => Decoder.fail(ProtocolError.UnknownCode(CodeKind.MenuItem, unknown.toLong, at))
                }
    } yield result

}
