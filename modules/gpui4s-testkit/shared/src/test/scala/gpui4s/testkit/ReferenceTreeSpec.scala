package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.StyleProperties
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object ReferenceTreeSpec extends Properties {

  override def tests: List[Test] = List(
    example("each command that is not valid gives its error", testErrors),
    example("InsertChild accepts each index up to the number of children", testInsert),
    property("MoveChild takes the child out first, and then uses the second index", testMove),
    example("RemoveChild keeps the node, and RemoveNode removes everything below it", testRemove),
    example("SetStyle keeps the other properties, and ClearStyle removes the named ones", testStyle),
    example("each state of a node has its own style", testStates),
    example("SetText, SetListeners and SetFocusability replace the earlier value", testReplace),
    example("images can have styles, listeners and the focus, and many nodes show 1 image", testImages),
    example("a text field keeps the last text and its placeholder", testTextField),
    example("the rows of a list need one index for each child, in order", testRows),
    example(
      "SetActions, SetKeyBindings and SetMenus replace the earlier values, and a removed node has no actions",
      testActions
    ),
    example("the window commands and Quit change the state", testWindows),
    example("a batch that does not decode, or has an unknown message, gives an error", testBatch),
    property("random commands give a tree or an error, and no exception", testRandom),
  )

  private def id(value: Long): NodeId = NodeId(value)

  private val window: WindowId       = WindowId(1L)
  private val options: WindowOptions = WindowOptions("title", 10.px, 20.px)

  private val png: ImageSource = ImageSource.bytes(ImageFormat.Png, ImageBytes(Array[Byte](1, 2)))
  private val svg: ImageSource = ImageSource.bytes(ImageFormat.Svg, ImageBytes.ofText("<svg/>"))

  /** 1 is a `Div` with the children 2 (`Div`) and 3 (`Text`). 2 has the child 4 (`Div`). 5 (`Div`) has no parent.
    * The window shows 1. 6 (`Img`) and 7 (`Svg`) have no parent and no image. The image 1 is a PNG, and the image 2 is an
    * SVG. 8 (`TextField`) has no parent and no text. 9 (`VirtualList`) has no parent and no rows.
    * 13 (`Canvas`) has no parent and shows nothing.
    */
  private val setup: List[Command] = List(
    Command.CreateNode(id(1L), NodeKind.Div),
    Command.CreateNode(id(2L), NodeKind.Div),
    Command.CreateNode(id(3L), NodeKind.Text),
    Command.CreateNode(id(4L), NodeKind.Div),
    Command.CreateNode(id(5L), NodeKind.Div),
    Command.CreateNode(id(6L), NodeKind.Img),
    Command.CreateNode(id(7L), NodeKind.Svg),
    Command.CreateNode(id(8L), NodeKind.TextField),
    Command.CreateNode(id(9L), NodeKind.VirtualList),
    Command.CreateNode(id(13L), NodeKind.Canvas),
    Command.AddImage(ImageId(1L), png),
    Command.AddImage(ImageId(2L), svg),
    Command.InsertChild(id(1L), ChildIndex(0), id(2L)),
    Command.InsertChild(id(1L), ChildIndex(1), id(3L)),
    Command.InsertChild(id(2L), ChildIndex(0), id(4L)),
    Command.OpenWindow(window, WindowRole.Main, options, id(1L)),
  )

  private def setFieldText(node: Long, text: String): Command =
    Command.SetFieldText(id(node), TextRevision(2L), TextUpdate.Replace, text)

  private def setRows(node: Long, count: Int, indexes: Int*): Command =
    Command.SetRows(
      id(node),
      RowCount.unsafeFrom(count),
      AbsoluteLength.InPixels(20.px),
      indexes.toList.map(RowIndex.unsafeFrom),
    )

  private def after(commands: Command*): ReferenceTree.Applied[ReferenceTree] =
    ReferenceTree.empty.applyAll(setup ::: commands.toList)

  private def children(tree: ReferenceTree, id: NodeId): Vector[Long] = tree.nodes.get(id) match {
    case Some(ReferenceNode.Div(_, _, _, children)) => children.map(_.value)
    case Some(ReferenceNode.VirtualList(_, _, _, children, _)) => children.map(_.value)
    case Some(
           ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
           ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _)
         ) | None =>
      Vector.empty
  }

  def testErrors: Result = {
    val unknown = id(99L)
    val zero    = ChildIndex(0)
    val cases   = List[(Command, ReferenceError)](
      Command.CreateNode(id(1L), NodeKind.Text)             -> ReferenceError.DuplicateNode(id(1L)),
      Command.RemoveNode(unknown)                           -> ReferenceError.UnknownNode(unknown),
      Command.RemoveNode(id(2L))                            -> ReferenceError.NodeInUse(id(2L)),
      Command.RemoveNode(id(1L))                            -> ReferenceError.NodeInUse(id(1L)),
      Command.InsertChild(unknown, zero, id(5L))            -> ReferenceError.UnknownNode(unknown),
      Command.InsertChild(id(1L), zero, unknown)            -> ReferenceError.UnknownNode(unknown),
      Command.InsertChild(id(3L), zero, id(5L))             -> ReferenceError.WrongKind(id(3L), NodeKind.Div),
      Command.InsertChild(id(1L), ChildIndex(3), id(5L))    ->
        ReferenceError.IndexOutOfRange(id(1L), ChildIndex(3), 2),
      Command.InsertChild(id(5L), zero, id(4L))             -> ReferenceError.NodeInUse(id(4L)),
      Command.InsertChild(id(5L), zero, id(1L))             -> ReferenceError.NodeInUse(id(1L)),
      Command.InsertChild(id(5L), zero, id(5L))             -> ReferenceError.Cycle(id(5L), id(5L)),
      Command.InsertChild(id(4L), zero, id(1L))             -> ReferenceError.Cycle(id(4L), id(1L)),
      Command.MoveChild(id(1L), ChildIndex(2), zero)        -> ReferenceError.IndexOutOfRange(id(1L), ChildIndex(2), 2),
      Command.MoveChild(id(1L), zero, ChildIndex(2))        -> ReferenceError.IndexOutOfRange(id(1L), ChildIndex(2), 2),
      Command.MoveChild(id(3L), zero, zero)                 -> ReferenceError.WrongKind(id(3L), NodeKind.Div),
      Command.RemoveChild(id(1L), id(4L))                   -> ReferenceError.NotAChild(id(1L), id(4L)),
      Command.RemoveChild(id(1L), unknown)                  -> ReferenceError.UnknownNode(unknown),
      Command.SetText(id(1L), "a")                          -> ReferenceError.WrongKind(id(1L), NodeKind.Text),
      Command.SetText(unknown, "a")                         -> ReferenceError.UnknownNode(unknown),
      Command.SetStyle(id(3L), StyleState.Base, List.empty) -> ReferenceError.WrongKind(id(3L), NodeKind.Div),
      Command.ClearStyle(unknown, StyleState.Base, List.empty)     -> ReferenceError.UnknownNode(unknown),
      Command.SetListeners(id(3L), Set.empty)                      -> ReferenceError.WrongKind(id(3L), NodeKind.Div),
      Command.SetFocusability(id(3L), Focusability.Focusable)      -> ReferenceError.WrongKind(id(3L), NodeKind.Div),
      Command.SetFocusability(unknown, Focusability.Focusable)     -> ReferenceError.UnknownNode(unknown),
      Command.FocusNode(id(1L))                                    -> ReferenceError.NotFocusable(id(1L)),
      Command.FocusNode(id(3L))                                    -> ReferenceError.WrongKind(id(3L), NodeKind.Div),
      Command.FocusNode(unknown)                                   -> ReferenceError.UnknownNode(unknown),
      Command.InsertChild(id(6L), zero, id(5L))                    -> ReferenceError.WrongKind(id(6L), NodeKind.Div),
      Command.InsertChild(id(7L), zero, id(5L))                    -> ReferenceError.WrongKind(id(7L), NodeKind.Div),
      Command.SetText(id(6L), "a")                                 -> ReferenceError.WrongKind(id(6L), NodeKind.Text),
      Command.SetText(id(7L), "a")                                 -> ReferenceError.WrongKind(id(7L), NodeKind.Text),
      Command.SetImage(unknown, ImageId(1L))                       -> ReferenceError.UnknownNode(unknown),
      Command.SetImage(id(1L), ImageId(1L))                        -> ReferenceError.WrongKind(id(1L), NodeKind.Img),
      Command.SetImage(id(3L), ImageId(1L))                        -> ReferenceError.WrongKind(id(3L), NodeKind.Img),
      Command.SetImage(id(6L), ImageId(9L))                        -> ReferenceError.UnknownImage(ImageId(9L)),
      Command.SetImage(id(7L), ImageId(1L))                        -> ReferenceError.NotSvg(ImageId(1L)),
      Command.SetImageStyle(unknown, ImageStyle.default)           -> ReferenceError.UnknownNode(unknown),
      Command.SetImageStyle(id(7L), ImageStyle.default)            -> ReferenceError.WrongKind(id(7L), NodeKind.Img),
      Command.AddImage(ImageId(1L), svg)                           -> ReferenceError.DuplicateImage(ImageId(1L)),
      Command.RemoveImage(ImageId(9L))                             -> ReferenceError.UnknownImage(ImageId(9L)),
      Command.OpenWindow(window, WindowRole.Main, options, id(5L)) -> ReferenceError.DuplicateWindow(window),
      Command.OpenWindow(WindowId(2L), WindowRole.Extra, options, id(4L))  -> ReferenceError.NodeInUse(id(4L)),
      Command.OpenWindow(WindowId(2L), WindowRole.Extra, options, id(1L))  -> ReferenceError.NodeInUse(id(1L)),
      Command.OpenWindow(WindowId(2L), WindowRole.Extra, options, unknown) -> ReferenceError.UnknownNode(unknown),
      Command.InsertChild(id(8L), zero, id(5L))         -> ReferenceError.WrongKind(id(8L), NodeKind.Div),
      Command.SetText(id(8L), "a")                      -> ReferenceError.WrongKind(id(8L), NodeKind.Text),
      Command.SetImage(id(8L), ImageId(1L))             -> ReferenceError.WrongKind(id(8L), NodeKind.Img),
      Command.SetImageStyle(id(8L), ImageStyle.default) -> ReferenceError.WrongKind(id(8L), NodeKind.Img),
      setFieldText(1L, "a")                             -> ReferenceError.WrongKind(id(1L), NodeKind.TextField),
      setFieldText(99L, "a")                            -> ReferenceError.UnknownNode(unknown),
      Command.SetPlaceholder(id(3L), "a")               -> ReferenceError.WrongKind(id(3L), NodeKind.TextField),
      setRows(1L, 1)                                    -> ReferenceError.WrongKind(id(1L), NodeKind.VirtualList),
      setRows(99L, 1)                                   -> ReferenceError.UnknownNode(unknown),
      setRows(9L, 1, 0)                                 -> ReferenceError.WrongRows(id(9L)),
      Command.SetText(id(9L), "a")                      -> ReferenceError.WrongKind(id(9L), NodeKind.Text),
      Command.SetImage(id(9L), ImageId(1L))             -> ReferenceError.WrongKind(id(9L), NodeKind.Img),
      Command.SetPlaceholder(id(9L), "a")               -> ReferenceError.WrongKind(id(9L), NodeKind.TextField),
      Command.SetActions(id(3L), List.empty)            -> ReferenceError.WrongKind(id(3L), NodeKind.Div),
      Command.SetActions(unknown, List.empty)           -> ReferenceError.UnknownNode(unknown),
      Command.CloseWindow(WindowId(2L))                 -> ReferenceError.UnknownWindow(WindowId(2L)),
      Command.SetWindowTitle(WindowId(2L), "a")         -> ReferenceError.UnknownWindow(WindowId(2L)),
      Command.BringWindowToFront(WindowId(2L))          -> ReferenceError.UnknownWindow(WindowId(2L)),
    )
    Result.all(
      Result.assert(after().isRight).log("the setup is valid") ::
        cases.map { case (command, error) => (after(command) ==== Left(error)).log(command.show) }
    )
  }

  def testInsert: Result =
    Result.all(
      List(0 -> Vector(5L, 2L, 3L), 1 -> Vector(2L, 5L, 3L), 2 -> Vector(2L, 3L, 5L)).map {
        case (index, expected) =>
          after(Command.InsertChild(id(1L), ChildIndex.unsafeFrom(index), id(5L))).map(children(_, id(1L))) ====
            Right(expected)
      }
    )

  def testMove: Property =
    for {
      size <- Gen.int(Range.linear(1, 8)).log("size")
      from <- Gen.int(Range.constant(0, size - 1)).log("from")
      to   <- Gen.int(Range.constant(0, size - 1)).log("to")
    } yield {
      val ids      = (0 until size).toVector.map(_.toLong + 10L)
      val commands = Command.CreateNode(id(1L), NodeKind.Div) ::
        ids.zipWithIndex.toList.flatMap {
          case (child, index) =>
            List(
              Command.CreateNode(id(child), NodeKind.Text),
              Command.InsertChild(id(1L), ChildIndex.unsafeFrom(index), id(child)),
            )
        }
      val move     = Command.MoveChild(id(1L), ChildIndex.unsafeFrom(from), ChildIndex.unsafeFrom(to))
      val result   = ReferenceTree.empty.applyAll(commands ::: List(move)).map(children(_, id(1L)))
      Result.all(
        List(
          result.map(_.lift(to)) ==== Right(ids.lift(from)),
          result.map(_.filterNot(ids.lift(from).contains)) ==== Right(ids.filterNot(ids.lift(from).contains)),
        )
      )
    }

  def testRemove: Result = {
    val detached = after(Command.RemoveChild(id(1L), id(2L)))
    val removed  = after(Command.RemoveChild(id(1L), id(2L)), Command.RemoveNode(id(2L)))
    Result.all(
      List(
        detached.map(tree => (children(tree, id(1L)), tree.nodes.size)) ==== Right((Vector(3L), 10)),
        after(
          Command.RemoveChild(id(1L), id(2L)),
          Command.InsertChild(id(5L), ChildIndex(0), id(2L)),
        ).map(children(_, id(5L))) ==== Right(Vector(2L)),
        removed.map(tree => (tree.nodes.keySet, tree.parents)) ====
          Right((Set(id(1L), id(3L), id(5L), id(6L), id(7L), id(8L), id(9L), id(13L)), Map(id(3L) -> id(1L)))),
      )
    )
  }

  private def style(tree: ReferenceTree): Set[StyleProperty] = tree.nodes.get(id(1L)) match {
    case Some(ReferenceNode.Div(styles, _, _, _)) => styles.getOrElse(StyleState.Base, Map.empty).values.toSet
    case Some(
           ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
           ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.VirtualList(_, _, _, _, _) |
           ReferenceNode.Canvas(_, _, _, _)
         ) | None =>
      Set.empty
  }

  def testStyle: Result = {
    val flex    = StyleProperty.Display(Display.Flex)
    val block   = StyleProperty.Display(Display.Block)
    val row     = StyleProperty.FlexDirection(FlexDirection.Row)
    val set     = Command.SetStyle(id(1L), StyleState.Base, List(flex, row))
    val replace = Command.SetStyle(id(1L), StyleState.Base, List(block))
    val clear   = Command.ClearStyle(id(1L), StyleState.Base, List(StylePropertyName.Display))
    Result.all(
      List(
        after(set, replace).map(style) ==== Right(Set(block, row)),
        after(set, clear).map(style) ==== Right(Set(row)),
        after(clear).map(style) ==== Right(Set.empty[StyleProperty]),
      )
    )
  }

  def testStates: Result = {
    val flex                                                     = StyleProperty.Display(Display.Flex)
    val block                                                    = StyleProperty.Display(Display.Block)
    def set(state: StyleState, property: StyleProperty): Command = Command.SetStyle(id(1L), state, List(property))
    def clear(state: StyleState): Command                        =
      Command.ClearStyle(id(1L), state, List(StylePropertyName.Display))
    def styles(commands: Command*): Map[StyleState, Set[StyleProperty]] =
      after(commands*).toOption.flatMap(_.nodes.get(id(1L))) match {
        case Some(ReferenceNode.Div(styles, _, _, _)) =>
          styles.map { case (state, style) => state -> style.values.toSet }
        case Some(
               ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
               ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.VirtualList(_, _, _, _, _) |
               ReferenceNode.Canvas(_, _, _, _)
             ) | None =>
          Map.empty
      }
    Result.all(
      List(
        styles(set(StyleState.Base, flex), set(StyleState.Hover, block)) ====
          Map(StyleState.Base -> Set(flex), StyleState.Hover -> Set(block)),
        styles(set(StyleState.Active, flex), set(StyleState.Hover, block), clear(StyleState.Hover)) ====
          Map(StyleState.Active -> Set(flex)),
      )
    )
  }

  def testReplace: Result = {
    val listening = Command.SetListeners(id(1L), Set(EventKind.Click))
    val focusable = Command.SetFocusability(id(1L), Focusability.Focusable)
    Result.all(
      List(
        after(Command.SetText(id(3L), "a"), Command.SetText(id(3L), "b")).map(_.nodes.get(id(3L))) ====
          Right(Some(ReferenceNode.Text("b"))),
        after(listening).map(_.nodes.get(id(1L))) ====
          Right(
            Some(ReferenceNode.Div(Map.empty, Set(EventKind.Click), Focusability.NotFocusable, Vector(id(2L), id(3L))))
          ),
        after(listening, Command.SetListeners(id(1L), Set.empty)).map(_.nodes.get(id(1L))) ====
          Right(Some(ReferenceNode.Div(Map.empty, Set.empty, Focusability.NotFocusable, Vector(id(2L), id(3L))))),
        after(focusable, Command.SetFocusability(id(1L), Focusability.TabStop(3)), Command.FocusNode(id(1L)))
          .map(_.nodes.get(id(1L))) ====
          Right(Some(ReferenceNode.Div(Map.empty, Set.empty, Focusability.TabStop(3), Vector(id(2L), id(3L))))),
      )
    )
  }

  def testImages: Result = {
    val style = ImageStyle(ObjectFit.Cover, ImageColors.Grayscale)
    val tree  = after(
      Command.CreateNode(id(12L), NodeKind.Img),
      Command.SetImage(id(6L), ImageId(1L)),
      Command.SetImage(id(12L), ImageId(1L)),
      Command.SetImage(id(7L), ImageId(2L)),
      Command.SetImageStyle(id(6L), style),
      Command.SetListeners(id(6L), Set(EventKind.Click)),
      Command.SetFocusability(id(7L), Focusability.Focusable),
      Command.FocusNode(id(7L)),
    )
    val plain = Focusability.NotFocusable
    Result.all(
      List(
        tree.map(_.nodes.get(id(6L))) ====
          Right(Some(ReferenceNode.Img(Map.empty, Set(EventKind.Click), plain, Some(ImageId(1L)), style))),
        tree.map(_.nodes.get(id(12L))) ====
          Right(Some(ReferenceNode.Img(Map.empty, Set.empty, plain, Some(ImageId(1L)), ImageStyle.default))),
        tree.map(_.nodes.get(id(7L))) ====
          Right(Some(ReferenceNode.Svg(Map.empty, Set.empty, Focusability.Focusable, Some(ImageId(2L))))),
        tree.map(_.images) ==== Right(Map(ImageId(1L) -> png, ImageId(2L) -> svg)),
        // The node keeps the ID of an image that is gone, and the commands do not show it.
        tree
          .flatMap(_.applyCommand(Command.RemoveImage(ImageId(2L))))
          .map(_.toCommands)
          .map(_.collect {
            case Command.SetImage(node, _) => node
          }) ==== Right(List(id(6L), id(12L))),
      )
    )
  }

  def testTextField: Result = {
    val tree = after(
      setFieldText(8L, "a"),
      setFieldText(8L, "b"),
      Command.SetPlaceholder(id(8L), "Name"),
      Command.SetListeners(id(8L), Set(EventKind.KeyDown)),
      Command.SetFocusability(id(8L), Focusability.Focusable),
      Command.WriteClipboard("copied"),
      Command.ReadClipboard(RequestId(1L)),
    )
    val text = FieldText(TextRevision(2L), TextUpdate.Replace, "b")
    Result.all(
      List(
        tree.map(_.nodes.get(id(8L))) ====
          Right(
            Some(ReferenceNode.TextField(Map.empty, Set(EventKind.KeyDown), Focusability.Focusable, text, "Name"))
          ),
        tree.flatMap(tree => ReferenceTree.empty.applyAll(tree.toCommands)).map(_.nodes) ==== tree.map(_.nodes),
      )
    )
  }

  def testActions: Result = {
    val save     = Action("save")
    val open     = Action("open")
    val bindings = List(KeyBinding(Shortcut.key(KeyName.Up), save))
    def actions(commands: Command*): ReferenceTree.Applied[Map[NodeId, List[Action]]] = after(commands*).map(_.actions)
    Result.all(
      List(
        actions(Command.SetActions(id(5L), List(save, open)), Command.SetActions(id(5L), List(open))) ====
          Right(Map(id(5L) -> List(open))),
        actions(Command.SetActions(id(5L), List(save)), Command.SetActions(id(5L), List.empty)) ==== Right(Map.empty),
        actions(Command.SetActions(id(5L), List(save)), Command.RemoveNode(id(5L))) ==== Right(Map.empty),
        after(Command.SetKeyBindings(bindings)).map(_.keyBindings) ==== Right(bindings),
        after(Command.SetKeyBindings(bindings), Command.SetKeyBindings(List.empty)).map(_.keyBindings) ====
          Right(List.empty),
        after(Command.SetMenus(Menu.standard)).map(_.menus) ==== Right(Menu.standard),
        after(Command.SetMenus(Menu.standard), Command.SetMenus(List.empty)).map(_.menus) ==== Right(List.empty),
        after(Command.SetMenus(Menu.standard)).map(_.toCommands.lastOption) ====
          Right(Some(Command.SetMenus(Menu.standard))),
        after(
          Command.ChoosePaths(RequestId(1L), PathKind.Files, OpenOptions.one),
          Command.ChooseSavePath(RequestId(2L), SaveOptions.default),
        ) ==== after(),
      )
    )
  }

  def testWindows: Result =
    Result.all(
      List(
        after().map(_.windows) ==== Right(Map(window -> ReferenceWindow(WindowRole.Main, options, id(1L)))),
        after(Command.SetWindowTitle(window, "new")).map(_.windows.get(window).map(_.options.title)) ==== Right(
          Some("new")
        ),
        after(Command.CloseWindow(window)).map(tree => (tree.windows.size, tree.nodes.size)) ==== Right((0, 10)),
        after(Command.CloseWindow(window), Command.RemoveNode(id(1L))).map(_.nodes.keySet) ====
          Right(Set(id(5L), id(6L), id(7L), id(8L), id(9L), id(13L))),
        after().map(_.app) ==== Right(AppState.Open),
        after(Command.Quit).map(_.app) ==== Right(AppState.Quit),
      )
    )

  def testBatch: Result = {
    val header  = CommandCodec.encode(List.empty)
    // One message with the unknown operation code 0x7fff and no payload.
    val skipped = header.updated(8, 1.toByte) ++ Array[Byte](0xff.toByte, 0x7f, 0, 0, 0, 0)
    Result.all(
      List(
        ReferenceTree.empty.applyBatch(CommandCodec.encode(setup)) ==== after(),
        ReferenceTree.empty.applyBatch(Array.empty) ====
          Left(ReferenceError.NotDecoded(ProtocolError.CutOff(4, 0, 0))),
        ReferenceTree.empty.applyBatch(skipped) ==== Left(ReferenceError.UnknownMessages(List(0x7fff))),
      )
    )
  }

  private def genId: Gen[NodeId] = Gen.long(Range.constant(1L, 6L)).map(NodeId(_))

  /** A command that changes one node, and not its place in the tree. */
  private[gpui4s] def genNodeCommand: Gen[Command] =
    Gen.choice1(
      for {
        id   <- genId
        text <- CoreGens.genText
      } yield Command.SetText(id, text),
      for {
        id         <- genId
        state      <- CoreGens.genOf(StyleState.values)
        properties <- Gen.list(ProtocolGens.genStyleProperty, Range.linear(0, 20))
      } yield Command.SetStyle(id, state, properties),
      for {
        id         <- genId
        state      <- CoreGens.genOf(StyleState.values)
        properties <- Gen.list(CoreGens.genOf(StylePropertyName.values), Range.linear(0, 40))
      } yield Command.ClearStyle(id, state, properties),
      for {
        id     <- genId
        events <- Gen.list(CoreGens.genOf(EventKind.values), Range.linear(0, 10))
      } yield Command.SetListeners(id, events.toSet),
      for {
        id           <- genId
        focusability <- CoreGens.genFocusability
      } yield Command.SetFocusability(id, focusability),
      for {
        id      <- genId
        actions <- Gen.list(Gen.elementUnsafe(CoreGens.Actions), Range.linear(0, 3))
      } yield Command.SetActions(id, actions),
      for {
        id    <- genId
        layer <- CoreGens.genLayer
      } yield Command.SetLayer(id, layer),
      for {
        id         <- genId
        transition <- CoreGens.genTransition.option
      } yield Command.SetTransition(id, transition),
      for {
        id        <- genId
        animation <- CoreGens.genAnimation.option
      } yield Command.SetAnimation(id, animation.map(StyleProperties.ofAnimation)),
      for {
        id     <- genId
        paints <- Gen.list(CoreGens.genPaint, Range.linear(0, 3))
      } yield Command.SetDrawing(id, paints),
      for {
        id    <- genId
        drag  <- Gen.elementUnsafe(List("a", "b")).option
        drops <- Gen.list(Gen.elementUnsafe(List("a", "b")), Range.linear(0, 2))
      } yield Command.SetDragDrop(id, drag, drops),
      Gen.list(CoreGens.genKeyBinding, Range.linear(0, 2)).map(Command.SetKeyBindings(_)),
      // Most lists of the random trees have few children, so many of these commands are valid.
      for {
        id      <- genId
        count   <- Gen.int(Range.constant(0, 6))
        height  <- CoreGens.genAbsoluteLength
        indexes <- Gen.list(Gen.int(Range.constant(0, 6)), Range.linear(0, 3))
      } yield Command
        .SetRows(id, RowCount.unsafeFrom(count), height, indexes.distinct.sorted.map(RowIndex.unsafeFrom)),
      genId.map(Command.FocusNode(_)),
      for {
        id    <- genId
        image <- genImageId
      } yield Command.SetImage(id, image),
      for {
        id    <- genId
        style <- CoreGens.genImageStyle
      } yield Command.SetImageStyle(id, style),
      for {
        id       <- genId
        revision <- Gen.long(Range.constant(0L, 3L)).map(TextRevision(_))
        update   <- CoreGens.genOf(TextUpdate.values)
        text     <- CoreGens.genText
      } yield Command.SetFieldText(id, revision, update, text),
      for {
        id   <- genId
        text <- CoreGens.genText
      } yield Command.SetPlaceholder(id, text),
      CoreGens.genText.map(Command.WriteClipboard(_)),
      Gen.constant(Command.ReadClipboard(RequestId(1L))),
      Gen.list(CoreGens.genMenu, Range.linear(0, 2)).map(Command.SetMenus(_)),
      CoreGens.genOpenOptions.map(Command.ChoosePaths(RequestId(1L), PathKind.Files, _)),
      CoreGens.genSaveOptions.map(Command.ChooseSavePath(RequestId(1L), _)),
      for {
        id     <- genImageId
        source <- CoreGens.genImageSource
      } yield Command.AddImage(id, source),
      genImageId.map(Command.RemoveImage(_)),
    )

  private def genImageId: Gen[ImageId] = Gen.long(Range.constant(1L, 3L)).map(ImageId(_))

  /** The IDs are from a small range, so that many commands are valid. */
  def testRows: Result = {
    val withRows = List(
      Command.CreateNode(id(10L), NodeKind.Div),
      Command.CreateNode(id(11L), NodeKind.Div),
      Command.InsertChild(id(9L), ChildIndex(0), id(10L)),
      Command.InsertChild(id(9L), ChildIndex(1), id(11L)),
      setRows(9L, 100, 3, 99),
    )

    def rowsAfter(command: Command*): ReferenceTree.Applied[List[Int]] =
      after((withRows ::: command.toList)*).map(_.nodes.get(id(9L)).toList.flatMap {
        case ReferenceNode.VirtualList(_, _, _, _, rows) => rows.indexes.map(_.value)
        case _ => List.empty
      })

    val wrong = List(setRows(9L, 100, 3), setRows(9L, 100, 3, 3), setRows(9L, 100, 4, 3), setRows(9L, 100, 3, 100))
    Result.all(
      (rowsAfter() ==== Right(List(3, 99))) ::
        (rowsAfter(setRows(9L, 100)) ==== Right(List.empty)) ::
        // After a change of the children, the indexes do not fit any more.
        (rowsAfter(Command.MoveChild(id(9L), ChildIndex(0), ChildIndex(1))) ==== Right(List.empty)) ::
        (rowsAfter(Command.RemoveChild(id(9L), id(10L))) ==== Right(List.empty)) ::
        wrong.map(command => (rowsAfter(command) ==== Left(ReferenceError.WrongRows(id(9L)))).log(command.show))
    )
  }

  private[gpui4s] def genCommand: Gen[Command] = {
    val genIndex = Gen.int(Range.constant(0, 3)).map(ChildIndex.unsafeFrom)
    Gen.choice1(
      for {
        id   <- genId
        kind <- CoreGens.genOf(NodeKind.values)
      } yield Command.CreateNode(id, kind),
      genId.map(Command.RemoveNode(_)),
      for {
        parent <- genId
        index  <- genIndex
        child  <- genId
      } yield Command.InsertChild(parent, index, child),
      for {
        parent <- genId
        from   <- genIndex
        to     <- genIndex
      } yield Command.MoveChild(parent, from, to),
      for {
        parent <- genId
        child  <- genId
      } yield Command.RemoveChild(parent, child),
      genNodeCommand,
      // Its IDs are from all `Long` values, so most of its commands are for a node that does not exist.
      ProtocolGens.genCommand,
    )
  }

  /** Each accepted command must keep the 2 directions of the tree equal. */
  def testRandom: Property =
    for {
      commands <- Gen.list(genCommand, Range.linear(0, 60)).log("commands")
    } yield {
      val tree = commands.foldLeft(ReferenceTree.empty)((tree, command) => tree.applyCommand(command).getOrElse(tree))
      val parents = tree.nodes.toList.flatMap { case (id, _) => children(tree, id).map(child => (NodeId(child), id)) }
      Result.all(
        List(
          parents.toMap ==== tree.parents,
          parents.length ==== tree.parents.size,
          Result.assert(tree.nodes.keySet.forall(TreeShape.ofReference(tree, _).isDefined)),
        )
      )
    }

}
