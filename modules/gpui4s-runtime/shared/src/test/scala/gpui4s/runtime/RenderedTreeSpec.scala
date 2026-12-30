package gpui4s.runtime

import gpui4s.core.*
import gpui4s.protocol.*
import hedgehog.*
import hedgehog.runner.*

import scala.annotation.tailrec

/** @author Kevin Lee
  * @since 2026-12-29
  */
object RenderedTreeSpec extends Properties {

  override def tests: List[Test] = List(
    example("the first tree creates each node before it inserts it", testCreate),
    property("the same element again gives no command and the same nodes", testSameElement),
    example("a changed text sends 1 command and keeps the ID", testChangedText),
    example("a new handler for the same event sends no command", testChangedHandler),
    example("a handler that comes or goes changes the listeners", testListeners),
    example("an action that comes or goes changes the actions, and a new message does not", testActions),
    example("the focusability changes with 1 command, and the handle needs none", testFocusability),
    example("a focus handle finds the first node that has it, also in a memo", testFocusTarget),
    example("a focus handle finds an img and an svg", testFocusTargetOfImage),
    example("a child of a different kind gets a new ID, and its neighbours keep theirs", testDifferentKind),
    example("children at the end come and go, and the others keep their IDs", testLength),
    example("a removed subtree leaves no node and no handler", testRemovedSubtree),
    example("the text of a removed text field is forgotten, also inside other elements", testRemovedField),
    property("an ID is never used again", testNewIds),
    example("a root that is a text goes into a div, and the root keeps its ID", testTextRoot),
    property("map changes the messages of the handlers below it", testMapped),
  )

  private val event: ClickEvent = ClickEvent(ClickSource.Mouse, Position(1.px, 2.px), Set.empty, ClickCount(1))

  private def id(value: Long): NodeId = NodeId(value)

  private def update(from: Element[Int], to: Element[Int]): RenderedTree.Rendering[Int] =
    RenderedTree.update(RenderedTree.create(from).tree, to)

  /** What a node shows, with the IDs of its children. */
  enum Shown {
    case Div(styles: StateStyles, listeners: Set[EventKind], focus: FocusOptions, children: Vector[NodeId])
    case Text(content: String)
    case Image(styles: StateStyles, listeners: Set[EventKind], focus: FocusOptions, picture: Picture)
    case Field(
      styles: StateStyles,
      listeners: Set[EventKind],
      focus: FocusOptions,
      content: String,
      placeholder: String,
    )
  }

  private def nodes(tree: RenderedTree[Int]): Map[NodeId, Shown] = {
    @tailrec
    def go(waiting: List[Rendered[Any]], done: Map[NodeId, Shown]): Map[NodeId, Shown] = waiting match {
      case Nil => done
      // The elements of this test have no list and no canvas.
      case (Rendered.VirtualList(_, _, _, _) | Rendered.Canvas(_, _, _, _)) :: rest => go(rest, done)
      case Rendered.Memo(_, _, _, inner, _) :: rest => go(inner :: rest, done)
      case Rendered.Text(id, content) :: rest => go(rest, done.updated(id, Shown.Text(content)))
      case Rendered.Image(id, styles, handlers, focus, picture) :: rest =>
        go(rest, done.updated(id, Shown.Image(styles, RenderedTree.listeners(handlers), focus, picture)))
      case Rendered.Field(id, styles, handlers, focus, content, placeholder) :: rest =>
        val shown = Shown.Field(styles, RenderedTree.listeners(handlers), focus, content, placeholder)
        go(rest, done.updated(id, shown))
      case Rendered.Div(id, styles, handlers, focus, _, children) :: rest =>
        val shown = Shown.Div(styles, RenderedTree.listeners(handlers), focus, children.map(_.id).toVector)
        go(children ::: rest, done.updated(id, shown))
    }
    go(List(tree.node), Map.empty)
  }

  private def children(tree: RenderedTree[Int], id: NodeId): Vector[NodeId] = nodes(tree).get(id) match {
    case Some(Shown.Div(_, _, _, children)) => children
    case Some(Shown.Text(_) | Shown.Image(_, _, _, _) | Shown.Field(_, _, _, _, _)) | None => Vector.empty
  }

  private def click(tree: RenderedTree[Int], id: NodeId): Option[ClickEvent => Option[Int]] =
    tree.handlers(id).flatMap(_.click)

  private def handlerCount(tree: RenderedTree[Int]): Int = nodes(tree).keys.count(click(tree, _).isDefined)

  def testCreate: Result = {
    val rendering = RenderedTree.create(div.flex.onClick(1)(text("a"), div(text("b"))))
    Result.all(
      List(
        rendering.commands ==== List(
          Command.CreateNode(id(1L), NodeKind.Div),
          Command.SetStyle(id(1L), StyleState.Base, List(StyleProperty.Display(Display.Flex))),
          Command.SetListeners(id(1L), Set(EventKind.Click)),
          Command.CreateNode(id(2L), NodeKind.Text),
          Command.SetText(id(2L), "a"),
          Command.InsertChild(id(1L), ChildIndex(0), id(2L)),
          Command.CreateNode(id(3L), NodeKind.Div),
          Command.InsertChild(id(1L), ChildIndex(1), id(3L)),
          Command.CreateNode(id(4L), NodeKind.Text),
          Command.SetText(id(4L), "b"),
          Command.InsertChild(id(3L), ChildIndex(0), id(4L)),
        ),
        rendering.tree.root ==== id(1L),
        rendering.tree.nextId ==== 5L,
      )
    )
  }

  def testSameElement: Property =
    for {
      element <- CoreGens.genElement(3).log("element")
    } yield {
      val first  = RenderedTree.create(element)
      val second = RenderedTree.update(first.tree, element)
      Result.all(
        List(
          second.commands ==== List.empty,
          nodes(second.tree) ==== nodes(first.tree),
          second.tree.nextId ==== first.tree.nextId,
        )
      )
    }

  def testChangedText: Result =
    update(div(text("a"), text("b")), div(text("a"), text("c"))).commands ====
      List(Command.SetText(id(3L), "c"))

  def testChangedHandler: Result = {
    val rendering = update(div.onClick(1), div.onClick(2))
    Result.all(
      List(
        rendering.commands ==== List.empty,
        click(rendering.tree, id(1L)).flatMap(_(event)) ==== Some(2),
      )
    )
  }

  def testFocusability: Result = {
    def set(focusability: Focusability): List[Command] = List(Command.SetFocusability(id(1L), focusability))
    val tracked                                        = div.trackFocus(FocusHandle.of(1))
    Result.all(
      List(
        RenderedTree.create(div.tabIndex(2)).commands ====
          Command.CreateNode(id(1L), NodeKind.Div) :: set(Focusability.TabStop(2)),
        update(div, div.focusable).commands ==== set(Focusability.Focusable),
        update(div.focusable, div.tabIndex(0)).commands ==== set(Focusability.TabStop(0)),
        update(div.tabIndex(0), div.tabIndex(1)).commands ==== set(Focusability.TabStop(1)),
        update(div.tabIndex(0), div).commands ==== set(Focusability.NotFocusable),
        update(tracked, div.trackFocus(FocusHandle.of(2))).commands ==== List.empty,
      )
    )
  }

  def testFocusTarget: Result = {
    val first                                  = FocusHandle.of(1)
    val second                                 = FocusHandle(Key("second"))
    def row(handle: FocusHandle): Element[Int] = memo(handle.key)(key => div(div.trackFocus(FocusHandle(key))))
    val tree                                   =
      RenderedTree.create(div(text("a"), row(first).map(_ + 1), row(second), div.trackFocus(second))).tree
    val changed                                = RenderedTree.update(tree, div(text("a"), row(second), row(first))).tree
    Result.all(
      List(
        tree.focusTarget(first) ==== Some(id(6L)),
        // The node 5 has the handle too, and it comes after this one in the tree.
        tree.focusTarget(second) ==== Some(id(7L)),
        tree.focusTarget(FocusHandle.of(3)) ==== None,
        // The nodes stay, and their handles are different.
        changed.focusTarget(first) ==== Some(id(7L)),
        changed.focusTarget(second) ==== Some(id(6L)),
      )
    )
  }

  def testFocusTargetOfImage: Result = {
    val first  = FocusHandle.of(1)
    val second = FocusHandle.of(2)
    val icon   = ImageBytes("<svg/>".getBytes("UTF-8"))
    val logo   = ImageSource.uri("https://example.com/a.png")
    val tree   = RenderedTree.create(div(text("a"), img(logo).trackFocus(first), svg(icon).trackFocus(second))).tree
    Result.all(
      List(
        tree.focusTarget(first) ==== Some(id(3L)),
        tree.focusTarget(second) ==== Some(id(4L)),
        tree.focusTarget(FocusHandle.of(3)) ==== None,
      )
    )
  }

  def testActions: Result = {
    val save                                   = Action("save")
    val open                                   = Action("open")
    def set(names: Action*): List[Command]     = List(Command.SetActions(id(1L), names.toList))
    def creates(element: Element[Int]): Result =
      RenderedTree.create(element).commands.contains(Command.SetActions(id(1L), List(open, save))) ==== true
    val both                                   = update(div, div.onAction(save, 1).onAction(open, 2))
    Result.all(
      List(
        // The order does not depend on the order of the calls.
        both.commands ==== set(open, save),
        both.tree.handlers(id(1L)).map(_.actions) ==== Some(Map(save -> 1, open -> 2)),
        update(div.onAction(save, 1), div.onAction(save, 2)).commands ==== List.empty,
        update(div.onAction(save, 1), div.onAction(open, 1)).commands ==== set(open),
        update(div.onAction(save, 1), div).commands ==== set(),
        creates(div.onAction(save, 1).onAction(open, 2)),
      ) ::: List[(Element[Int], Element[Int])](
        textField("")                                    -> textField("").onAction(save, 1),
        img(ImageSource.uri("a"))                        -> img(ImageSource.uri("a")).onAction(save, 1),
        virtualList(Vector(1), 9.px)(identity)(_ => div) ->
          virtualList(Vector(1), 9.px)(identity)(_ => div).onAction(save, 1),
      ).map {
        // They are the child of the root.
        case (before, after) =>
          Result.all(
            List(
              update(div(before), div(after)).commands ==== List(Command.SetActions(id(2L), List(save))),
              Result.assert(RenderedTree.create(div(after)).commands.contains(Command.SetActions(id(2L), List(save)))),
            )
          )
      }
    )
  }

  def testListeners: Result = {
    val gone = update(div.onClick(1), div)
    Result.all(
      List(
        update(div, div.onClick(1)).commands ==== List(Command.SetListeners(id(1L), Set(EventKind.Click))),
        gone.commands ==== List(Command.SetListeners(id(1L), Set.empty)),
        // One kind goes and another one comes, so the number of handlers stays the same.
        update(div.onClick(1), div.onHover(_ => 1)).commands ====
          List(Command.SetListeners(id(1L), Set(EventKind.Hover))),
        update(div.onHover(_ => 1), div.onHover(_ => 2)).commands ==== List.empty,
        update(
          div,
          div
            .onClick(1)
            .onMouseDown(MouseButton.Left, 1)
            .onMouseUp(MouseButton.Left, 1)
            .onMouseMove(_ => 1)
            .onHover(_ => 1)
            .onScroll(_ => 1)
            .onKeyDown(KeyName.Enter, 1)
            .onKeyUp(KeyName.Enter, 1)
            .onFocus(1)
            .onBlur(1)
            .onDismiss(1),
        ).commands ==== List(Command.SetListeners(id(1L), EventKind.values.toSet)),
        update(div.flex.hover(Style.empty.flex), div.flex.active(Style.empty.flex)).commands ==== List(
          Command.ClearStyle(id(1L), StyleState.Hover, List(StylePropertyName.Display)),
          Command.SetStyle(id(1L), StyleState.Active, List(StyleProperty.Display(Display.Flex))),
        ),
        handlerCount(gone.tree) ==== 0,
      )
    )
  }

  def testDifferentKind: Result = {
    val rendering = update(div(text("a"), text("b"), text("c")), div(text("a"), div, text("c")))
    Result.all(
      List(
        rendering.commands ==== List(
          Command.RemoveChild(id(1L), id(3L)),
          Command.RemoveNode(id(3L)),
          Command.CreateNode(id(5L), NodeKind.Div),
          Command.InsertChild(id(1L), ChildIndex(1), id(5L)),
        ),
        children(rendering.tree, id(1L)) ==== Vector(id(2L), id(5L), id(4L)),
      )
    )
  }

  def testLength: Result = {
    val longer  = update(div(text("a")), div(text("a"), text("b"), text("c")))
    val shorter = RenderedTree.update(longer.tree, div(text("a")))
    Result.all(
      List(
        children(longer.tree, id(1L)) ==== Vector(id(2L), id(3L), id(4L)),
        shorter.commands ==== List(
          Command.RemoveChild(id(1L), id(3L)),
          Command.RemoveNode(id(3L)),
          Command.RemoveChild(id(1L), id(4L)),
          Command.RemoveNode(id(4L)),
        ),
        children(shorter.tree, id(1L)) ==== Vector(id(2L)),
      )
    )
  }

  def testRemovedSubtree: Result = {
    val rendering = update(div(div(button("a").onClick(1), button("b").onClick(2))), div)
    Result.all(
      List(
        rendering.commands ==== List(Command.RemoveChild(id(1L), id(2L)), Command.RemoveNode(id(2L))),
        nodes(rendering.tree).keySet ==== Set(id(1L)),
        handlerCount(rendering.tree) ==== 0,
      )
    )
  }

  def testRemovedField: Result = {
    val field                             = textField("a").key(1)
    val inside                            = div(div(memo("b")(textField(_)))).key(2)
    val both                              = RenderedTree.create[Int](div(field, inside)).tree
    def count(element: Element[Int]): Int = RenderedTree.update(both, element).tree.fields.entries.size
    List(count(div(field, inside)), count(div(inside)), count(div(field)), count(div(text("c")))) ====
      List(2, 1, 1, 0)
  }

  def testNewIds: Property =
    for {
      elements <- Gen.list(CoreGens.genElement(3), Range.linear(1, 6)).log("elements")
    } yield {
      val first            = RenderedTree.create(elements.headOption.getOrElse(text("")))
      val (_, allCommands) = elements.drop(1).foldLeft((first.tree, first.commands)) {
        case ((tree, commands), element) =>
          val rendering = RenderedTree.update(tree, element)
          (rendering.tree, commands ::: rendering.commands)
      }
      val created          = allCommands.collect { case Command.CreateNode(id, _) => id }
      created.distinct.length ==== created.length
    }

  def testTextRoot: Result = {
    val toText = update(div.flex.onClick(1), text("a"))
    Result.all(
      List(
        toText.tree.root ==== id(1L),
        toText.commands ==== List(
          Command.ClearStyle(id(1L), StyleState.Base, List(StylePropertyName.Display)),
          Command.SetListeners(id(1L), Set.empty),
          Command.CreateNode(id(2L), NodeKind.Text),
          Command.SetText(id(2L), "a"),
          Command.InsertChild(id(1L), ChildIndex(0), id(2L)),
        ),
        RenderedTree.update(toText.tree, text("b")).commands ==== List(Command.SetText(id(2L), "b")),
      )
    )
  }

  def testMapped: Property =
    for {
      n <- Gen.int(Range.linear(-100, 100)).log("n")
      a <- Gen.int(Range.linear(-100, 100)).log("a")
      b <- Gen.int(Range.linear(-100, 100)).log("b")
    } yield {
      val element = div(button("x").onClick(n).map(_ + a), button("y").onClick(n)).map(_ * b)
      val tree    = RenderedTree.create(element).tree
      children(tree, id(1L)).toList.map(child => click(tree, child).flatMap(_(event))) ====
        List(Some((n + a) * b), Some(n * b))
    }

}
