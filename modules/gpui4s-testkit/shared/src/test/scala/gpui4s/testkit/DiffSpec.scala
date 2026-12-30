package gpui4s.testkit

import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.core.CoreGens.SiblingKeys
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicInteger
import scala.annotation.tailrec

/** Checks the diff with keys and memos. The commands go to a [[ReferenceTree]], which shows what a backend has.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object DiffSpec extends Properties {

  override def tests: List[Test] = List(
    property(
      "random elements with keys and memos: the tree is equal to the element, and no unused node stays",
      testTree
    )
      .config(_.copy(testLimit = 500)),
    property("a child with a key keeps its node, and only the necessary children move", testKeys).config(
      _.copy(testLimit = 500)
    ),
    example("moving 1 child of 1000 sends 1 command", testMoveOne),
    example("children with no key match by their position among the children with no key", testUnkeyed),
    example("the same key with a different kind gives a new node", testKeyOfOtherKind),
    example("the last key wins, and a key works through map", testLastKey),
    example("a key on the root has no effect", testRootKey),
    example("a duplicate key: the first child keeps its node, and the report comes once", testDuplicate),
    example("an equal dependency: render runs 0 times, no command, and the handlers work", testMemoHit),
    example("a different dependency: render runs 1 time, and the nodes stay", testMemoMiss),
    example("map around a memo uses the newest function", testMemoMap),
    example("a memo moves with its key", testMemoMoves),
    example("a memo goes with its element and with its key", testMemoGoes),
    example("2 calls of memo at the same place with an equal dependency both show their result", testMemoSites),
    example("memos with dependencies of different types can take the place of each other", testMemoTypes),
    example("an equal memo inside a memo that changed does not render again", testNestedMemo),
    example("a memo can be the root, also when it gives a text", testMemoRoot),
    example("the key inside a memo has no effect on the parent", testKeyInMemo),
    example("an image that shows already sends no bytes again", testImageOnce),
    example("an image goes when its last node goes, also inside a memo", testImageRelease),
    example("an image that moves to another node in the same pass stays", testImageMoves),
    example("an equal memo with an image keeps it", testImageInMemo),
    example("an img in the place of an svg is a new node", testImageKinds),
    example("100000 levels with keys, memos and maps do not overflow the stack", testDeep),
    example("100000 memos, maps and keys around 1 node do not overflow the stack", testDeepNode),
  )

  private val event: ClickEvent = ClickEvent(ClickSource.Mouse, Position(1.px, 2.px), Set.empty, ClickCount(1))

  /** The rendered tree, and the tree of the backend after the same commands. */
  final private case class Both(
    rendered: RenderedTree[Int],
    reference: Either[ReferenceError, ReferenceTree],
    commands: List[Command],
    errors: List[RuntimeError],
  ) {
    def update(element: Element[Int]): Both = {
      val rendering = RenderedTree.update(rendered, element)
      Both(rendering.tree, reference.flatMap(_.applyAll(rendering.commands)), rendering.commands, rendering.errors).fill
    }

    /** Gives each virtual list all its rows, and each canvas a size, as a backend with a large window does. A row can have
      * a list too.
      */
    @tailrec
    def fill: Both = {
      val short  = rendered.lists.entries.collectFirst {
        case (id, entry) if entry.rows.length =!= entry.source.count => (id, entry.source.count)
      }
      val noSize = rendered.canvases.entries.collectFirst { case (id, Canvases.Entry(_, None, _)) => id }
      short
        .flatMap {
          case (id, count) => RenderedTree.showRows(rendered, id, Lists.RowRange(0, count), Set.empty)
        }
        .orElse(noSize.flatMap { id =>
          val sized = rendered.canvases.resized(id, TreeShape.DefaultCanvasSize)
          RenderedTree.showDrawing(rendered.copy(canvases = sized), id)
        }) match {
        case Some(rendering) =>
          Both(
            rendering.tree,
            reference.flatMap(_.applyAll(rendering.commands)),
            commands ::: rendering.commands,
            errors ::: rendering.errors,
          ).fill
        case None => this
      }
    }

    /** The IDs of the nodes, from the root down and from the first child to the last. */
    def ids: List[NodeId] = {
      val nodes = reference.fold(_ => Map.empty[NodeId, ReferenceNode], _.nodes)
      @tailrec
      def go(waiting: List[NodeId], done: List[NodeId]): List[NodeId] = waiting match {
        case Nil => done.reverse
        case id :: rest =>
          nodes.get(id) match {
            case Some(ReferenceNode.Div(_, _, _, children)) => go(children.toList ::: rest, id :: done)
            case Some(ReferenceNode.VirtualList(_, _, _, children, _)) => go(children.toList ::: rest, id :: done)
            case Some(
                   ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
                   ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _)
                 ) | None =>
              go(rest, id :: done)
          }
      }
      go(List(rendered.root), List.empty)
    }

    def childIds(id: NodeId): List[NodeId] = reference.toOption.flatMap(_.nodes.get(id)) match {
      case Some(ReferenceNode.Div(_, _, _, children)) => children.toList
      case Some(ReferenceNode.VirtualList(_, _, _, children, _)) => children.toList
      case Some(
             ReferenceNode.Text(_) | ReferenceNode.Img(_, _, _, _, _) | ReferenceNode.Svg(_, _, _, _) |
             ReferenceNode.TextField(_, _, _, _, _) | ReferenceNode.Canvas(_, _, _, _)
           ) | None =>
        List.empty
    }

    /** The IDs of the children of the root. */
    def children: List[NodeId] = childIds(rendered.root)

    /** What a click on each node sends. */
    def messages: List[Option[Int]] = ids.map(rendered.handlers(_).flatMap(_.click).flatMap(_(event)))

    /** What each event on each node sends. It is `None` for a text. */
    def results: List[Option[List[Option[Option[Int]]]]] =
      ids.map(rendered.handlers(_).map(CoreGens.NodeEvents.simple.resultsOf(_)))

    /** What a click on the innermost button sends. [[messages]] goes through the tree for each node, so it is too slow
      * for a deep tree.
      */
    def innermost: Option[Int] =
      ids.dropRight(1).lastOption.flatMap(rendered.handlers(_)).flatMap(_.click).flatMap(_(event))
  }

  private def both(element: Element[Int]): Both = {
    val rendering = RenderedTree.create(element)
    Both(rendering.tree, ReferenceTree.empty.applyAll(rendering.commands), rendering.commands, rendering.errors).fill
  }

  /** What each event on each node of the element must send, in the order of [[Both.ids]]. */
  private def expectedResults(element: Element[Int]): List[Option[List[Option[Option[Int]]]]] = {
    enum Waiting {
      case Of[A](element: Element[A], toMsg: A => Int)
    }
    @tailrec
    def go(
      waiting: List[Waiting],
      done: List[Option[List[Option[Option[Int]]]]],
    ): List[Option[List[Option[Option[Int]]]]] = waiting match {
      case Nil => done.reverse
      case Waiting.Of(Element.Text(_), _) :: rest => go(rest, None :: done)
      case Waiting.Of(Element.Mapped(inner, f), toMsg) :: rest => go(Waiting.Of(inner, f.andThen(toMsg)) :: rest, done)
      case Waiting.Of(Element.Keyed(_, inner), toMsg) :: rest => go(Waiting.Of(inner, toMsg) :: rest, done)
      case Waiting.Of(Element.Memo(_, dependency, _, render), toMsg) :: rest =>
        go(Waiting.Of(render(dependency), toMsg) :: rest, done)
      case Waiting.Of(Element.Img(_, handlers, _, _, _), toMsg) :: rest =>
        go(rest, CoreGens.NodeEvents.simple.resultsOf(handlers).map(_.map(_.map(toMsg))).some :: done)
      case Waiting.Of(Element.Svg(_, handlers, _, _), toMsg) :: rest =>
        go(rest, CoreGens.NodeEvents.simple.resultsOf(handlers).map(_.map(_.map(toMsg))).some :: done)
      case Waiting.Of(Element.TextField(_, handlers, _, _, _), toMsg) :: rest =>
        go(rest, CoreGens.NodeEvents.simple.resultsOf(handlers).map(_.map(_.map(toMsg))).some :: done)
      case Waiting.Of(Element.Canvas(_, handlers, _, _), toMsg) :: rest =>
        go(rest, CoreGens.NodeEvents.simple.resultsOf(handlers).map(_.map(_.map(toMsg))).some :: done)
      case Waiting.Of(Element.VirtualList(_, handlers, _, _, rows), toMsg) :: rest =>
        val results = CoreGens.NodeEvents.simple.resultsOf(handlers).map(_.map(_.map(toMsg)))
        go(
          (0 until rows.count).toList.map(index => Waiting.Of(rows.elementAt(index), toMsg)) ::: rest,
          results.some :: done,
        )
      case Waiting.Of(Element.Div(_, handlers, _, children), toMsg) :: rest =>
        val results = CoreGens.NodeEvents.simple.resultsOf(handlers).map(_.map(_.map(toMsg)))
        go(children.map(Waiting.Of(_, toMsg)) ::: rest, results.some :: done)
    }
    go(List(Waiting.Of(element, identity[Int])), List.empty)
  }

  /** The different images of a tree. The backend must have each of them one time, and no other image. */
  private def sourcesOf(shape: TreeShape): Set[ImageSource] = shape
    .nodes
    .map(_.content)
    .collect {
      case TreeShape.Content.Img(_, _, _, source, _) => source
      case TreeShape.Content.Svg(_, _, _, source) => source
    }
    .flatten
    .toSet

  /** The backend shows the element, and it has no other node and no other image. */
  private def shows(tree: Both, element: Element[Int]): Result = {
    val expected = TreeShape.ofView(element)
    // A root that is a text or an image has a `div` around it.
    val around   = List.fill(expected.nodes.length - TreeShape.ofElement(element).nodes.length)(
      CoreGens.NodeEvents.simple.resultsOf(Handlers.none: Handlers[Int]).some
    )
    Result.all(
      List(
        tree.reference.map(TreeShape.ofReference(_, tree.rendered.root)) ==== Right(Some(expected)),
        tree.reference.map(_.nodes.size) ==== Right(expected.nodes.length),
        tree.reference.map(_.images.values.toList.length) ==== Right(sourcesOf(expected).size),
        tree.reference.map(_.images.values.toSet) ==== Right(sourcesOf(expected)),
        tree.results ==== around ::: expectedResults(element),
      )
    )
  }

  def testTree: Property =
    for {
      elements <-
        Gen.list(CoreGens.genElementWith(3, SiblingKeys.CanRepeat), Range.linear(1, 8)).log("elements")
    } yield {
      val first        = both(elements.headOption.getOrElse(text("")))
      val (_, results) = elements.zipWithIndex.mapAccumulate(first) {
        case (tree, (element, index)) =>
          val next = if (index === 0) tree else tree.update(element)
          (next, shows(next, element).log(s"element ${index.show}"))
      }
      Result.all(results)
    }

  private def longestIncreasing(order: List[Int]): Int =
    order
      .foldLeft(List.empty[(Int, Int)]) { (ends, item) =>
        (item, ends.collect { case (end, length) if end < item => length }.maxOption.getOrElse(0) + 1) :: ends
      }
      .map { case (_, length) => length }
      .maxOption
      .getOrElse(0)

  private def genKeys: Gen[List[Int]] =
    Gen.list(Gen.int(Range.constant(0, 30)), Range.linear(0, 20)).map(_.distinct)

  def testKeys: Property =
    for {
      before <- genKeys.log("before")
      after  <- genKeys.log("after")
    } yield {
      def view(keys: List[Int]): Element[Int] = div(keys.map(key => button(key.show).onClick(key).key(key))*)
      val first                               = both(view(before))
      val second                              = first.update(view(after))
      val oldIds                              = before.zip(first.children).toMap
      val newIds                              = after.zip(second.children).toMap
      val stay                                = after.filter(before.contains)
      val moves = second.commands.collect { case move @ Command.MoveChild(_, _, _) => move }
      Result.all(
        List(
          shows(second, view(after)),
          stay.map(newIds.get) ==== stay.map(oldIds.get),
          Result.assert(after.filterNot(before.contains).forall(key => newIds.get(key).forall(!first.ids.contains(_)))),
          moves.length ==== stay.length - longestIncreasing(stay.map(before.indexOf(_))),
          second.commands.count {
            case Command.CreateNode(_, _) => true
            case _ => false
          } ==== (after.length - stay.length) * 2,
        )
      )
    }

  private def rows(keys: List[Int]): Element[Int] = div(keys.map(key => text(key.show).key(key))*)

  def testMoveOne: Result = {
    val keys = (0 until 1000).toList
    val tree = both(rows(keys))
    Result.all(
      List(
        tree.update(rows(keys.drop(1) ::: keys.take(1))).commands ====
          List(Command.MoveChild(NodeId(1L), ChildIndex(0), ChildIndex(999))),
        tree.update(rows(999 :: keys.dropRight(1))).commands ====
          List(Command.MoveChild(NodeId(1L), ChildIndex(999), ChildIndex(0))),
        tree.update(rows(keys.patch(10, List.empty, 1).patch(500, List(10), 0))).commands ====
          List(Command.MoveChild(NodeId(1L), ChildIndex(10), ChildIndex(500))),
      )
    )
  }

  def testUnkeyed: Result = {
    val before = both(div(text("a"), text("b")))
    val after  = before.update(div(text("new").key(1), text("a"), text("c")))
    val moved  = after.update(div(text("a"), text("c"), text("new").key(1)))
    Result.all(
      List(
        after.children.drop(1) ==== before.children,
        moved.children ==== after.children.drop(1) ::: after.children.take(1),
        moved.commands ==== List(Command.MoveChild(NodeId(1L), ChildIndex(0), ChildIndex(2))),
      )
    )
  }

  def testKeyOfOtherKind: Result = {
    val before = both(div(text("a").key(1), text("b").key(2)))
    val after  = before.update(div(text("b").key(2), div.key(1)))
    Result.all(
      List(
        after.children.take(1) ==== before.children.drop(1),
        Result.assert(!before.ids.exists(after.children.drop(1).contains)),
        shows(after, div(text("b"), div)),
      )
    )
  }

  def testLastKey: Result = {
    val before = both(div(text("a").key(1).key(2), text("b").key(3)))
    val after  = before.update(div(text("b").key(3).map(identity[Int]), text("a").key(9).map(identity[Int]).key(2)))
    after.children ==== before.children.reverse
  }

  def testRootKey: Result = {
    val before = both(div(text("a")).key(1))
    val after  = before.update(div(text("a")).key(2))
    Result.all(List(after.commands ==== List.empty, after.ids ==== before.ids))
  }

  private def duplicateKeys(errors: List[RuntimeError]): List[(NodeId, Key)] = errors.collect {
    case RuntimeError.DuplicateKey(parent, key) => (parent, key)
  }

  def testDuplicate: Result = {
    def view(keys: Int*): Element[Int] = div(keys.toList.map(key => text(key.show).key(key))*)
    val first                          = both(view(1, 2))
    val second                         = first.update(view(2, 1, 2, 2))
    val same                           = second.update(view(2, 1, 2, 2))
    val moved                          = same.update(view(1, 2, 2, 2))
    val gone                           = moved.update(view(1, 2))
    val again                          = gone.update(view(1, 2, 1))
    Result.all(
      List(
        duplicateKeys(first.errors) ==== List.empty,
        second.children.take(2) ==== first.children.reverse,
        duplicateKeys(second.errors) ==== List((NodeId(1L), Key.Number(2L))),
        same.commands ==== List.empty,
        duplicateKeys(same.errors) ==== List.empty,
        moved.children ==== List(1, 0, 2, 3).flatMap(second.children.lift(_).toList),
        duplicateKeys(moved.errors) ==== List.empty,
        gone.children ==== first.children,
        duplicateKeys(again.errors) ==== List((NodeId(1L), Key.Number(1L))),
        duplicateKeys(both(view(5, 5, 5)).errors) ==== List((NodeId(1L), Key.Number(5L))),
      )
    )
  }

  /** A button that counts how often its `render` runs. */
  private def counted(calls: AtomicInteger)(n: Int): Element[Int] = memo(n) { n =>
    val _ = calls.incrementAndGet()
    div(button(n.show).onClick(n))
  }

  def testMemoHit: Result = {
    val calls  = new AtomicInteger(0)
    val first  = both(div(counted(calls)(5)))
    val after1 = calls.get
    val second = first.update(div(counted(calls)(5)))
    Result.all(
      List(
        after1 ==== 1,
        calls.get ==== 1,
        second.commands ==== List.empty,
        second.messages ==== List(None, None, Some(5), None),
      )
    )
  }

  def testMemoMiss: Result = {
    val calls  = new AtomicInteger(0)
    val first  = both(div(counted(calls)(5)))
    val second = first.update(div(counted(calls)(6)))
    Result.all(
      List(
        calls.get ==== 2,
        second.commands ==== first.ids.drop(3).map(Command.SetText(_, "6")),
        second.messages ==== List(None, None, Some(6), None),
      )
    )
  }

  def testMemoMap: Result = {
    val calls                          = new AtomicInteger(0)
    def view(added: Int): Element[Int] = div(counted(calls)(5).map(_ + added).map(_ * 2)).map(_ - 1)
    val first                          = both(view(1))
    val second                         = first.update(view(10))
    Result.all(
      List(
        calls.get ==== 1,
        first.messages ==== List(None, None, Some(11), None),
        second.commands ==== List.empty,
        second.messages ==== List(None, None, Some(29), None),
      )
    )
  }

  def testMemoMoves: Result = {
    val calls                               = new AtomicInteger(0)
    def view(keys: List[Int]): Element[Int] =
      div(keys.zipWithIndex.map { case (key, index) => counted(calls)(key).map(_ * 100 + index).key(key) }*)
    val first                               = both(view(List(1, 2, 3)))
    val second                              = first.update(view(List(3, 1, 2)))
    Result.all(
      List(
        calls.get ==== 3,
        second.commands ==== List(Command.MoveChild(NodeId(1L), ChildIndex(2), ChildIndex(0))),
        second.messages.flatten ==== List(300, 101, 202),
      )
    )
  }

  def testMemoGoes: Result = {
    val calls    = new AtomicInteger(0)
    val first    = both(div(counted(calls)(1).key(1)))
    val otherKey = first.update(div(counted(calls)(1).key(2)))
    val calls2   = calls.get
    val removed  = otherKey.update(div)
    val back     = removed.update(div(counted(calls)(1).key(2)))
    Result.all(
      List(
        calls2 ==== 2,
        Result.assert(!otherKey.children.exists(first.children.contains)),
        removed.reference.map(_.nodes.size) ==== Right(1),
        calls.get ==== 3,
        shows(back, div(div(button("1").onClick(1)))),
      )
    )
  }

  def testMemoSites: Result = {
    def view(tab: Int): Element[Int] =
      div(if (tab === 0) memo(1)(n => text(s"a ${n.show}")) else memo(1)(n => text(s"b ${n.show}")))
    val first                        = both(view(0))
    Result.all(List(shows(first, div(text("a 1"))), shows(first.update(view(1)), div(text("b 1")))))
  }

  def testMemoTypes: Result = {
    def view(tab: Int): Element[Int] = div(
      tab match {
        case 0 => memo("x")(text)
        case 1 => memo(List(1, 2))(items => text(items.mkString))
        case _ => memo(List("a", "b"))(items => text(items.mkString))
      }
    )
    val (_, texts)                   = List(1, 2, 0, 2).mapAccumulate(both(view(0))) { (tree, tab) =>
      val next = tree.update(view(tab))
      (next, shows(next, view(tab)))
    }
    Result.all(texts)
  }

  def testNestedMemo: Result = {
    val inner                      = new AtomicInteger(0)
    val outer                      = new AtomicInteger(0)
    def view(n: Int): Element[Int] = memo(n) { n =>
      val _ = outer.incrementAndGet()
      div(text(n.show), counted(inner)(7).map(_ + n))
    }.map(_ * 2)
    val first                      = both(div(view(1)))
    val second                     = first.update(div(view(2)))
    Result.all(
      List(
        outer.get ==== 2,
        inner.get ==== 1,
        second.commands.length ==== 1,
        second.messages.flatten ==== List(18),
      )
    )
  }

  def testMemoRoot: Result = {
    val calls                      = new AtomicInteger(0)
    def view(n: Int): Element[Int] = memo(n) { n =>
      val _ = calls.incrementAndGet()
      if (n > 2) text(n.show) else div(button(n.show).onClick(n))
    }
    val (_, results)               = List(1, 1, 2, 3, 3, 4, 1).mapAccumulate(both(view(1))) { (tree, n) =>
      val next = tree.update(view(n))
      (next, next.reference.map(TreeShape.ofReference(_, NodeId(1L))) ==== Right(Some(TreeShape.ofView(view(n)))))
    }
    Result.all(results)
  }

  /** The runtime matches a child before it calls `render`, so it cannot see the key. */
  def testKeyInMemo: Result = {
    def view(keys: Int*): Element[Int] = div(keys.toList.map(key => memo(key)(key => text(key.show).key(key)))*)
    val first                          = both(view(1, 2))
    val second                         = first.update(view(2, 1))
    Result.all(List(second.children ==== first.children, shows(second, view(2, 1))))
  }

  private val depth: Int = 100000

  /** Each level is a `div` in a memo with a key and a `map`. All memos change with the label. */
  private val red: ImageSource  = ImageSource.bytes(ImageFormat.Png, ImageBytes(Array[Byte](1)))
  private val blue: ImageSource = ImageSource.bytes(ImageFormat.Png, ImageBytes(Array[Byte](2)))

  /** The commands that add or remove an image. */
  private def imageCommands(tree: Both): List[Command] = tree.commands.collect {
    case add @ Command.AddImage(_, _) => add
    case remove @ Command.RemoveImage(_) => remove
  }

  def testImageOnce: Result = {
    // Each call makes new values with the same bytes, as a `view` that does not use a `val`.
    def view(label: String): Element[Int] = {
      val source = ImageSource.bytes(ImageFormat.Png, ImageBytes(Array[Byte](1)))
      div(text(label), img(source), img(source).grayscale)
    }
    val first                             = both(view("a"))
    val second                            = first.update(view("a"))
    val third                             = second.update(view("b"))
    val restyled = third.update(div(text("b"), img(red).objectFit(ObjectFit.Cover), img(red).grayscale))
    Result.all(
      List(
        shows(first, view("a")),
        imageCommands(first) ==== List(Command.AddImage(ImageId(1L), red)),
        second.commands ==== List.empty,
        third.commands ==== List(Command.SetText(first.children.headOption.getOrElse(NodeId(0L)), "b")),
        restyled.commands ==== first.children.lift(1).toList.map {
          Command.SetImageStyle(_, ImageStyle(ObjectFit.Cover, ImageColors.Original))
        },
      )
    )
  }

  def testImageRelease: Result = {
    val both2       = both(div(img(red), div(memo(1)(_ => div(img(red), img(blue))))))
    val one         = both2.update(div(img(red)))
    val none        = one.update(div(text("a")))
    val again       = none.update(div(img(red)))
    val replaced    = again.update(div(img(blue)))
    val changedRoot = replaced.update(img(red))
    Result.all(
      List(
        imageCommands(both2) ==== List(Command.AddImage(ImageId(1L), red), Command.AddImage(ImageId(2L), blue)),
        imageCommands(one) ==== List(Command.RemoveImage(ImageId(2L))),
        imageCommands(none) ==== List(Command.RemoveImage(ImageId(1L))),
        // No node shows the image when the backend removes it.
        none.commands.lastOption ==== Some(Command.RemoveImage(ImageId(1L))),
        // It never uses an ID again.
        imageCommands(again) ==== List(Command.AddImage(ImageId(3L), red)),
        imageCommands(replaced) ==== List(Command.AddImage(ImageId(4L), blue), Command.RemoveImage(ImageId(3L))),
        replaced.children ==== again.children,
        shows(changedRoot, img(red)),
      )
    )
  }

  def testImageMoves: Result = {
    val first  = both(div(img(red).key(1), text("a").key(2)))
    val second = first.update(div(div(img(red)).key(3), text("a").key(2)))
    val third  = both(div(img(red), img(blue))).update(div(img(blue), img(red)))
    Result.all(
      List(
        imageCommands(second) ==== List.empty,
        shows(second, div(div(img(red)), text("a"))),
        imageCommands(third) ==== List.empty,
        shows(third, div(img(blue), img(red))),
      )
    )
  }

  def testImageInMemo: Result = {
    def view(label: String): Element[Int] = div(text(label), memo(1)(_ => img(red)))
    val second                            = both(view("a")).update(view("b"))
    Result.all(List(imageCommands(second) ==== List.empty, shows(second, view("b"))))
  }

  def testImageKinds: Result = {
    val icon   = ImageBytes.ofText("<svg/>")
    val source = ImageSource.bytes(ImageFormat.Svg, icon)
    val first  = both(div(svg(icon)))
    val second = first.update(div(img(source)))
    Result.all(
      List(
        // Both kinds use the same image of the backend.
        imageCommands(first) ==== List(Command.AddImage(ImageId(1L), source)),
        imageCommands(second) ==== List.empty,
        Result.assert(second.children =!= first.children),
        shows(second, div(img(source))),
      )
    )
  }

  def testDeep: Result = {
    final case class Level(element: Element[Int], label: String)
    given levelEq: cats.Eq[Level]         = cats.Eq.by(_.label)
    def deep(label: String): Element[Int] =
      (1 to depth).foldLeft[Element[Int]](button(label).onClick(0)) { (element, level) =>
        memo(Level(element, label))(level => div(level.element.map(_ + 1))).key(level % 3)
      }
    val first                             = both(deep("a"))
    val second                            = first.update(deep("b"))
    val same                              = second.update(deep("b"))
    val gone                              = same.update(text("end"))
    Result.all(
      List(
        first.reference.map(_.nodes.size) ==== Right(depth + 2),
        first.innermost ==== Some(depth),
        second.commands.collect { case Command.SetText(_, content) => content } ==== List("b"),
        second.innermost ==== Some(depth),
        same.commands ==== List.empty,
        gone.reference.map(_.nodes.size) ==== Right(2),
      )
    )
  }

  def testDeepNode: Result = {
    final case class Around(element: Element[Int], label: Int)
    given aroundEq: cats.Eq[Around]    = cats.Eq.by(_.label)
    def deep(label: Int): Element[Int] =
      (1 to depth).foldLeft[Element[Int]](button("a").onClick(label)) { (element, level) =>
        memo(Around(element, label))(_.element).map(_ + 1).key(level)
      }
    val first                          = both(div(deep(1)))
    val second                         = first.update(div(deep(2)))
    val same                           = second.update(div(deep(2)))
    val ids                            = first.children
    Result.all(
      List(
        first.innermost ==== Some(depth + 1),
        second.innermost ==== Some(depth + 2),
        second.children.length ==== ids.length,
        same.commands ==== List.empty,
        same.innermost ==== Some(depth + 2),
      )
    )
  }

}
