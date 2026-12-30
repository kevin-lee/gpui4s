package gpui4s.runtime

import cats.data.AndThen
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*

import scala.annotation.tailrec

/** The tree that the backend has now, with the ID of each node.
  *
  * @param node   the root. The protocol cannot change the root of a window, so a root that is a text goes into a `Div`
  * @param nextId the ID of the next node. An ID is never used again
  * @param images the images that the nodes show
  * @param fields the text in the window for each text field
  * @author Kevin Lee
  * @since 2026-12-29
  */
final private[gpui4s] case class RenderedTree[Msg](
  node: Rendered[Msg],
  nextId: Long,
  images: Images,
  fields: Fields,
)

/** The diff: it compares an element with the tree of the backend, and gives the commands that change the tree.
  *
  * An element can have a great depth, so each function is a loop, and the work that waits is in data.
  */
private[gpui4s] object RenderedTree {

  /** The new tree, the commands that make it, and the problems of the element. */
  final case class Rendering[Msg](tree: RenderedTree[Msg], commands: List[Command], errors: List[RuntimeError])

  extension [Msg](tree: RenderedTree[Msg]) {
    def root: NodeId                                = tree.node.id
    def handlers(id: NodeId): Option[Handlers[Msg]] = tree.node.handlers(id)

    def focusTarget(handle: FocusHandle): Option[NodeId] = tree.node.focusTarget(handle)
  }

  private val Root: NodeId = NodeId(1L)

  /** Makes a tree for the first element. The caller opens a window with the root.
    *
    * It calls the functions of the memos, and they can throw.
    */
  def create[Msg](element: Element[Msg]): Rendering[Msg] =
    renderRoot(none, element, Out(Root.value + 1L, List.empty, List.empty, Images.empty, Fields.empty))

  /** Changes the tree to show `element`.
    *
    * A child with a key matches the child that had the same key. A child with no key matches by its position among the
    * children with no key. A node keeps its ID when the matching element has the same kind. If not, the node is removed
    * and a new node takes its place.
    *
    * It calls the function of a memo only when no equal memo was at its place. The functions can throw.
    */
  def update[Msg](tree: RenderedTree[Msg], element: Element[Msg]): Rendering[Msg] =
    renderRoot(tree.node.some, element, Out(tree.nextId, List.empty, List.empty, tree.images, tree.fields))

  /** What the loop made until now. The last command and the last error come first. */
  final private case class Out(
    nextId: Long,
    commands: List[Command],
    errors: List[RuntimeError],
    images: Images,
    fields: Fields,
  )
  private object Out {
    extension (out: Out) {
      def add(commands: List[Command]): Out =
        if (commands.isEmpty) out else out.copy(commands = commands reverse_::: out.commands)
    }
  }

  // The elements

  /** An element without its `Mapped` and `Keyed` levels. */
  sealed private trait Core[Msg]

  final private case class MemoCore[D, A, Msg](memo: Element.Memo[D, A], toMsg: AndThen[A, Msg]) extends Core[Msg]

  /** An element that is a node. */
  private enum NodeCore[Msg] extends Core[Msg] {
    case Div(styles: StateStyles, handlers: Handlers[Msg], focus: FocusOptions, children: Children[Msg])
    case Text(content: String)
    case Image(styles: StateStyles, handlers: Handlers[Msg], focus: FocusOptions, picture: Picture)
    case Field(
      styles: StateStyles,
      handlers: Handlers[Msg],
      focus: FocusOptions,
      content: String,
      placeholder: String,
    )
  }

  private enum Children[Msg] {
    case Of[A, Msg](elements: List[Element[A]], toMsg: AndThen[A, Msg]) extends Children[Msg]
  }

  final private case class Peeled[Msg](key: Option[Key], core: Core[Msg])

  /** `AndThen` composes the functions of many `Mapped` levels without a deep call. The first key is the outer one. */
  @tailrec
  private def peel[A, Msg](element: Element[A], toMsg: AndThen[A, Msg], key: Option[Key]): Peeled[Msg] =
    element match {
      case Element.Mapped(inner, f) => peel(inner, AndThen(f).andThen(toMsg), key)
      case Element.Keyed(innerKey, inner) => peel(inner, toMsg, key.orElse(innerKey.some))
      case Element.Text(content) => Peeled(key, NodeCore.Text(content))
      case Element.Div(styles, handlers, focus, children) =>
        Peeled(key, NodeCore.Div(styles, handlers.map(toMsg), focus, Children.Of(children, toMsg)))
      case Element.Img(styles, handlers, focus, source, style) =>
        Peeled(key, NodeCore.Image(styles, handlers.map(toMsg), focus, Picture.Img(source, style)))
      case Element.Svg(styles, handlers, focus, data) =>
        Peeled(key, NodeCore.Image(styles, handlers.map(toMsg), focus, Picture.Svg(data)))
      case Element.TextField(styles, handlers, focus, content, placeholder) =>
        Peeled(key, NodeCore.Field(styles, handlers.map(toMsg), focus, content, placeholder))
      case memo @ Element.Memo(_, _, _, _) => Peeled(key, MemoCore(memo, toMsg))
    }

  private def peelAll[Msg](children: Children[Msg]): List[Peeled[Msg]] = children match {
    case Children.Of(elements, toMsg) => elements.map(peel(_, toMsg, none))
  }

  private def identityOf[A]: AndThen[A, A] = AndThen(identity[A])

  // The memos

  /** The memos around a node that must render again, from the inner one to the outer one. */
  private enum Layers[A, Msg] {
    case End[Msg]() extends Layers[Msg, Msg]
    case Memo[D, A, B, Msg](site: MemoSite[D], dependency: D, toMsg: AndThen[A, B], outer: Layers[B, Msg])
        extends Layers[A, Msg]
  }

  @tailrec
  private def close[A, Msg](rendered: Rendered[A], layers: Layers[A, Msg]): Rendered[Msg] = layers match {
    case Layers.End() => rendered
    case Layers.Memo(site, dependency, toMsg, outer) =>
      close(Rendered.Memo(rendered.id, site, dependency, rendered, toMsg), outer)
  }

  /** What the diff does with one element. */
  private enum Resolved[Msg] {

    /** An equal memo was at the same place, so there is nothing below it to do. */
    case Reused(rendered: Rendered[Msg])

    /** `old` is a node of the same kind and not a memo. */
    case Changed[A, Msg](core: NodeCore[A], old: Option[Rendered[Any]], layers: Layers[A, Msg]) extends Resolved[Msg]
  }

  /** Calls the functions of the memos that changed, until the kind of the node is known. */
  @tailrec
  private def resolve[A, Msg](core: Core[A], old: Option[Rendered[Any]], layers: Layers[A, Msg]): Resolved[Msg] =
    core match {
      case MemoCore(memo, toMsg) =>
        old.flatMap(previousMemo(memo, _)) match {
          case Some(previous) if memo.dependencyEq.eqv(previous.dependency, memo.dependency) =>
            Resolved.Reused(
              close(Rendered.Memo(previous.nodeId, previous.site, previous.dependency, previous.inner, toMsg), layers)
            )
          case Some(_) | None =>
            val inner = peel(memo.render(memo.dependency), identityOf, none).core
            resolve(inner, old.map(withoutMemo), Layers.Memo(memo.site, memo.dependency, toMsg, layers))
        }
      case node: NodeCore[A] =>
        Resolved.Changed(node, old.map(withoutMemos).filter(isSameKind(_, node)), layers)
    }

  /** The memo of the same call of `memo` at this node.
    *
    * The cast is correct, because one place in the source code gives one type for the dependency. The macro of
    * [[gpui4s.core.MemoSite]] does not accept a place where the type is a type parameter.
    */
  @SuppressWarnings(Array("org.wartremover.warts.AsInstanceOf"))
  private def previousMemo[D, A](memo: Element.Memo[D, A], old: Rendered[Any]): Option[Rendered.Memo[D, A, Any]] =
    old match {
      case previous @ Rendered.Memo(_, site, _, _, _) if memo.site.isSamePlace(site) =>
        previous.asInstanceOf[Rendered.Memo[D, A, Any]].some // scalafix:ok
      case Rendered.Memo(_, _, _, _, _) | Rendered.Div(_, _, _, _, _, _) | Rendered.Text(_, _) |
           Rendered.Image(_, _, _, _, _) | Rendered.Field(_, _, _, _, _, _) =>
        none
    }

  private def withoutMemo(rendered: Rendered[Any]): Rendered[Any] = rendered match {
    case Rendered.Memo(_, _, _, inner, _) => inner
    case Rendered.Div(_, _, _, _, _, _) | Rendered.Text(_, _) | Rendered.Image(_, _, _, _, _) |
         Rendered.Field(_, _, _, _, _, _) =>
      rendered
  }

  @tailrec
  private def withoutMemos(rendered: Rendered[Any]): Rendered[Any] = rendered match {
    case Rendered.Memo(_, _, _, inner, _) => withoutMemos(inner)
    case Rendered.Div(_, _, _, _, _, _) | Rendered.Text(_, _) | Rendered.Image(_, _, _, _, _) |
         Rendered.Field(_, _, _, _, _, _) =>
      rendered
  }

  /** The diff calls it for each node, so it makes no object. */
  private def isSameKind[Msg](rendered: Rendered[Any], core: NodeCore[Msg]): Boolean = (rendered, core) match {
    case (Rendered.Div(_, _, _, _, _, _), NodeCore.Div(_, _, _, _)) | (Rendered.Text(_, _), NodeCore.Text(_)) |
         (Rendered.Field(_, _, _, _, _, _), NodeCore.Field(_, _, _, _, _)) =>
      true
    case (Rendered.Image(_, _, _, _, old), NodeCore.Image(_, _, _, picture)) => old.kind === picture.kind
    case (
           Rendered.Div(_, _, _, _, _, _),
           NodeCore.Text(_) | NodeCore.Image(_, _, _, _) | NodeCore.Field(_, _, _, _, _)
         ) |
         (Rendered.Text(_, _), NodeCore.Div(_, _, _, _) | NodeCore.Image(_, _, _, _) | NodeCore.Field(_, _, _, _, _)) |
         (Rendered.Image(_, _, _, _, _), NodeCore.Div(_, _, _, _) | NodeCore.Text(_) | NodeCore.Field(_, _, _, _, _)) |
         (Rendered.Field(_, _, _, _, _, _), NodeCore.Div(_, _, _, _) | NodeCore.Text(_) | NodeCore.Image(_, _, _, _)) |
         (Rendered.Memo(_, _, _, _, _), _) =>
      false
  }

  // The loop

  final private case class Place(parent: NodeId, index: Int)

  /** An element that has its node. */
  private enum Planned[Msg] {
    case Done(rendered: Rendered[Msg])

    /** `place` is there for a new node. */
    case Visit[A, Msg](
      id: NodeId,
      core: NodeCore[A],
      old: Option[Rendered[Any]],
      place: Option[Place],
      layers: Layers[A, Msg],
    ) extends Planned[Msg]
  }

  /** A `Div` whose children are not complete. `P` is the type of the messages around its memos. */
  final private case class Open[Msg, P, R](
    id: NodeId,
    styles: StateStyles,
    handlers: Handlers[Msg],
    focus: FocusOptions,
    keys: List[ChildKey],
    layers: Layers[Msg, P],
    outer: Outer[P, R],
  )

  /** What is around a `Div`. `R` is the type of the messages of the root. */
  private enum Outer[P, R] {
    case Window[R]() extends Outer[R, R]

    /** `done` has the children before the `Div`, the last one first. */
    case Parent[P, Q, R](open: Open[P, Q, R], waiting: List[Planned[P]], done: List[Rendered[P]]) extends Outer[P, R]
  }

  private def renderRoot[Msg](old: Option[Rendered[Msg]], element: Element[Msg], out: Out): Rendering[Msg] =
    resolve(peel(element, identityOf[Msg], none).core, old, Layers.End()) match {
      case Resolved.Reused(rendered) => toRendering(rendered, out)
      case Resolved.Changed(core, _, layers) =>
        /* The old root is always a `Div`, also when the element is something else. */
        openRoot(rootOf(core), old.map(withoutMemos), layers, out)
    }

  private def rootOf[A](core: NodeCore[A]): NodeCore[A] = core match {
    case NodeCore.Text(content) => around(Element.Text(content))
    case NodeCore.Image(styles, handlers, focus, Picture.Img(source, style)) =>
      around(Element.Img(styles, handlers, focus, source, style))
    case NodeCore.Image(styles, handlers, focus, Picture.Svg(data)) =>
      around(Element.Svg(styles, handlers, focus, data))
    case NodeCore.Field(styles, handlers, focus, content, placeholder) =>
      around(new Element.TextField(styles, handlers, focus, content, placeholder))
    case NodeCore.Div(_, _, _, _) => core
  }

  private def around[A](element: Element[A]): NodeCore[A] =
    NodeCore.Div(
      StateStyles.empty,
      Handlers.none,
      FocusOptions.none,
      Children.Of(List(element), identityOf[A]),
    )

  private def openRoot[A, Msg](
    core: NodeCore[A],
    old: Option[Rendered[Any]],
    layers: Layers[A, Msg],
    out: Out,
  ): Rendering[Msg] = {
    val visit = new Planned.Visit(Root, core, old, none, layers)
    enter(visit, Outer.Window(), out) match {
      case Entered.Leaf(rendered, next) => toRendering(rendered, next)
      case Entered.Inside(open, waiting, next) => run(open, waiting, List.empty, next)
    }
  }

  /** An image goes last, because no node shows it then. */
  private def toRendering[Msg](node: Rendered[Msg], visited: Out): Rendering[Msg] = {
    val out                = visited.fields.due.foldLeft(visited) { (out, id) =>
      node.fieldText(id).fold(out.copy(fields = out.fields.remove(id)))(showText(id, _, out))
    }
    val (images, removals) = out.images.settle
    Rendering(RenderedTree(node, out.nextId, images, out.fields), out.commands reverse_::: removals, out.errors.reverse)
  }

  /** Goes through the tree from the root down, and from the first child to the last. A `Div` is complete after its last
    * child.
    */
  @tailrec
  private def run[Msg, P, R](
    open: Open[Msg, P, R],
    waiting: List[Planned[Msg]],
    done: List[Rendered[Msg]],
    out: Out,
  ): Rendering[R] = waiting match {
    case Nil =>
      val div =
        close(Rendered.Div(open.id, open.styles, open.handlers, open.focus, open.keys, done.reverse), open.layers)
      open.outer match {
        case Outer.Window() => toRendering(div, out)
        case Outer.Parent(parent, next, before) => run(parent, next, div :: before, out)
      }
    case Planned.Done(rendered) :: rest => run(open, rest, rendered :: done, out)
    case (visit @ Planned.Visit(_, _, _, _, _)) :: rest =>
      enter(visit, Outer.Parent(open, rest, done), out) match {
        case Entered.Leaf(rendered, next) => run(open, rest, rendered :: done, next)
        case Entered.Inside(inner, children, next) => run(inner, children, List.empty, next)
      }
  }

  private enum Entered[P, R] {
    case Leaf(rendered: Rendered[P], out: Out)
    case Inside[Msg, P, R](open: Open[Msg, P, R], children: List[Planned[Msg]], out: Out) extends Entered[P, R]
  }

  /** Makes or changes one node, and plans its children. */
  private def enter[A, P, R](visit: Planned.Visit[A, P], outer: Outer[P, R], out: Out): Entered[P, R] = {
    val id = visit.id
    visit.core match {
      case NodeCore.Text(content) =>
        val commands = visit.old match {
          case Some(Rendered.Text(_, before)) =>
            if (before === content) List.empty else List(Command.SetText(id, content))
          case Some(
                 Rendered.Div(_, _, _, _, _, _) | Rendered.Memo(_, _, _, _, _) | Rendered.Image(_, _, _, _, _) |
                 Rendered.Field(_, _, _, _, _, _)
               ) | None =>
            Command.CreateNode(id, NodeKind.Text) :: Command.SetText(id, content) :: insert(id, visit.place)
        }
        Entered.Leaf(close(Rendered.Text(id, content), visit.layers), out.add(commands))

      case image @ NodeCore.Image(styles, handlers, focus, picture) =>
        val rendered = Rendered.Image(id, styles, handlers, focus, picture)
        Entered.Leaf(close(rendered, visit.layers), enterImage(id, image, visit.old, visit.place, out))

      case field @ NodeCore.Field(styles, handlers, focus, content, placeholder) =>
        val rendered = Rendered.Field(id, styles, handlers, focus, content, placeholder)
        Entered.Leaf(close(rendered, visit.layers), enterField(id, field, visit.old, visit.place, out))

      case NodeCore.Div(styles, handlers, focus, children) =>
        val events = listeners(handlers)
        visit.old match {
          case Some(Rendered.Div(_, oldStyles, oldHandlers, oldFocus, oldKeys, oldChildren)) =>
            val listening = if (hasSameKinds(handlers, oldHandlers)) List.empty else setListeners(id, events)
            val changed   = out
              .add(StyleProperties.commands(id, oldStyles, styles))
              .add(listening)
              .add(setFocusability(id, oldFocus, focus))
            open(
              visit,
              styles,
              handlers,
              focus,
              planChildren(id, oldChildren, oldKeys, peelAll(children), changed),
              outer
            )
          case Some(
                 Rendered.Text(_, _) | Rendered.Memo(_, _, _, _, _) | Rendered.Image(_, _, _, _, _) |
                 Rendered.Field(_, _, _, _, _, _)
               ) | None =>
            val listening = if (events.isEmpty) List.empty else setListeners(id, events)
            val created   = out
              .add(List(Command.CreateNode(id, NodeKind.Div)))
              .add(StyleProperties.commands(id, StateStyles.empty, styles))
              .add(listening)
              .add(setFocusability(id, FocusOptions.none, focus))
              .add(insert(id, visit.place))
            open(
              visit,
              styles,
              handlers,
              focus,
              planChildren(id, List.empty, List.empty, peelAll(children), created),
              outer
            )
        }
    }
  }

  /** Makes or changes a node with an image. The bytes cross only when no node showed the image before. */
  private def enterImage[A](
    id: NodeId,
    core: NodeCore.Image[A],
    old: Option[Rendered[Any]],
    place: Option[Place],
    out: Out,
  ): Out = {
    old match {
      case Some(Rendered.Image(_, oldStyles, oldHandlers, oldFocus, oldPicture)) =>
        val listening =
          if (hasSameKinds(core.handlers, oldHandlers)) List.empty else setListeners(id, listeners(core.handlers))
        val changed   = out
          .add(StyleProperties.commands(id, oldStyles, core.styles))
          .add(listening)
          .add(setFocusability(id, oldFocus, core.focus))
        val shown     =
          if (oldPicture.source === core.picture.source) {
            changed
          } else {
            val next = showImage(id, core.picture.source, changed)
            next.copy(images = next.images.release(oldPicture.source))
          }
        shown.add(setImageStyle(id, oldPicture.imageStyle, core.picture.imageStyle))
      case Some(
             Rendered.Div(_, _, _, _, _, _) | Rendered.Text(_, _) | Rendered.Memo(_, _, _, _, _) |
             Rendered.Field(_, _, _, _, _, _)
           ) | None =>
        val events    = listeners(core.handlers)
        val listening = if (events.isEmpty) List.empty else setListeners(id, events)
        val created   = out
          .add(List(Command.CreateNode(id, core.picture.kind)))
          .add(StyleProperties.commands(id, StateStyles.empty, core.styles))
          .add(listening)
          .add(setFocusability(id, FocusOptions.none, core.focus))
        showImage(id, core.picture.source, created)
          .add(setImageStyle(id, ImageStyle.default, core.picture.imageStyle))
          .add(insert(id, place))
    }
  }

  /** Makes or changes a text field. The text is compared with the window, because a person can have changed it. */
  private def enterField[A](
    id: NodeId,
    core: NodeCore.Field[A],
    old: Option[Rendered[Any]],
    place: Option[Place],
    out: Out,
  ): Out = {
    val events = listeners(core.handlers)
    old match {
      case Some(Rendered.Field(_, oldStyles, oldHandlers, oldFocus, _, oldPlaceholder)) =>
        val listening   = if (hasSameKinds(core.handlers, oldHandlers)) List.empty else setListeners(id, events)
        val placeholder = if (oldPlaceholder === core.placeholder) List.empty else setPlaceholder(id, core.placeholder)
        val changed     = out
          .add(StyleProperties.commands(id, oldStyles, core.styles))
          .add(listening)
          .add(setFocusability(id, oldFocus, core.focus))
          .add(placeholder)
        showText(id, core.content, changed)
      case Some(
             Rendered.Div(_, _, _, _, _, _) | Rendered.Text(_, _) | Rendered.Memo(_, _, _, _, _) |
             Rendered.Image(_, _, _, _, _)
           ) | None =>
        val listening   = if (events.isEmpty) List.empty else setListeners(id, events)
        val placeholder = if (core.placeholder.isEmpty) List.empty else setPlaceholder(id, core.placeholder)
        val created     = out
          .add(List(Command.CreateNode(id, NodeKind.TextField)))
          .add(StyleProperties.commands(id, StateStyles.empty, core.styles))
          .add(listening)
          .add(setFocusability(id, FocusOptions.none, core.focus))
          .add(placeholder)
        showText(id, core.content, created).add(insert(id, place))
    }
  }

  private def setPlaceholder(id: NodeId, text: String): List[Command] = List(Command.SetPlaceholder(id, text))

  private def showText(id: NodeId, text: String, out: Out): Out = {
    val (fields, commands) = out.fields.display(id, text)
    out.copy(fields = fields).add(commands)
  }

  private def showImage(id: NodeId, source: ImageSource, out: Out): Out = {
    val (images, image, commands) = out.images.acquire(source)
    out.copy(images = images).add(commands ::: List(Command.SetImage(id, image)))
  }

  private def setImageStyle(id: NodeId, old: ImageStyle, style: ImageStyle): List[Command] =
    if (old === style) List.empty else List(Command.SetImageStyle(id, style))

  /** These nodes and everything below them are gone. Their images have fewer nodes now, and their text fields have no
    * text in the window.
    */
  @tailrec
  private def release(waiting: List[Rendered[Any]], out: Out): Out = waiting match {
    case Nil => out
    case Rendered.Div(_, _, _, _, _, children) :: rest => release(children ::: rest, out)
    case Rendered.Text(_, _) :: rest => release(rest, out)
    case Rendered.Memo(_, _, _, inner, _) :: rest => release(inner :: rest, out)
    case Rendered.Image(_, _, _, _, picture) :: rest =>
      release(rest, out.copy(images = out.images.release(picture.source)))
    case Rendered.Field(id, _, _, _, _, _) :: rest => release(rest, out.copy(fields = out.fields.remove(id)))
  }

  private def open[A, P, R](
    visit: Planned.Visit[A, P],
    styles: StateStyles,
    handlers: Handlers[A],
    focus: FocusOptions,
    plan: ChildPlan[A],
    outer: Outer[P, R],
  ): Entered[P, R] =
    Entered.Inside(Open(visit.id, styles, handlers, focus, plan.keys, visit.layers, outer), plan.children, plan.out)

  private def insert(id: NodeId, place: Option[Place]): List[Command] =
    place.map { case Place(parent, index) => Command.InsertChild(parent, ChildIndex.unsafeFrom(index), id) }.toList

  private def setListeners(id: NodeId, events: Set[EventKind]): List[Command] = List(Command.SetListeners(id, events))

  private def setFocusability(id: NodeId, old: FocusOptions, focus: FocusOptions): List[Command] =
    if (old.focusability === focus.focusability) List.empty
    else List(Command.SetFocusability(id, focus.focusability))

  /** It is the same as a comparison of [[listeners]], and makes no `Set`. */
  private def hasSameKinds[A, B](a: Handlers[A], b: Handlers[B]): Boolean =
    a.click.isDefined === b.click.isDefined &&
      a.mouseDown.isDefined === b.mouseDown.isDefined &&
      a.mouseUp.isDefined === b.mouseUp.isDefined &&
      a.mouseMove.isDefined === b.mouseMove.isDefined &&
      a.hover.isDefined === b.hover.isDefined &&
      a.scroll.isDefined === b.scroll.isDefined &&
      a.keyDown.isDefined === b.keyDown.isDefined &&
      a.keyUp.isDefined === b.keyUp.isDefined &&
      a.focus.isDefined === b.focus.isDefined &&
      a.blur.isDefined === b.blur.isDefined

  /** The kinds of events that have a handler. */
  def listeners[Msg](handlers: Handlers[Msg]): Set[EventKind] =
    if (handlers.isEmpty) {
      Set.empty
    } else {
      EventKind
        .values
        .filter {
          case EventKind.Click => handlers.click.isDefined
          case EventKind.MouseDown => handlers.mouseDown.isDefined
          case EventKind.MouseUp => handlers.mouseUp.isDefined
          case EventKind.MouseMove => handlers.mouseMove.isDefined
          case EventKind.Hover => handlers.hover.isDefined
          case EventKind.Scroll => handlers.scroll.isDefined
          case EventKind.KeyDown => handlers.keyDown.isDefined
          case EventKind.KeyUp => handlers.keyUp.isDefined
          case EventKind.Focus => handlers.focus.isDefined
          case EventKind.Blur => handlers.blur.isDefined
        }
        .toSet
    }

  // The children of one node

  final private case class ChildPlan[Msg](keys: List[ChildKey], children: List[Planned[Msg]], out: Out)

  /** A child of the old tree, and its index there. */
  final private case class OldChild(index: Int, rendered: Rendered[Any])

  /** Decides which children stay, go, move and come.
    *
    * All removals run first. Then the children that stay move into their new order. Then the insertions run from the
    * first place to the last. So each index is valid when the backend uses it.
    */
  private def planChildren[Msg](
    parent: NodeId,
    old: List[Rendered[Any]],
    oldKeys: List[ChildKey],
    elements: List[Peeled[Msg]],
    out: Out,
  ): ChildPlan[Msg] = {
    val oldChildren        = old.zipWithIndex.map { case (rendered, index) => OldChild(index, rendered) }
    val matching           = matchChildren(parent, oldChildren, oldKeys, elements)
    val resolved           = elements.zip(matching.old).map {
      case (element, candidate) => (resolve(element.core, candidate.map(_.rendered), Layers.End[Msg]()), candidate)
    }
    val kept               = resolved.flatMap {
      case (Resolved.Reused(_) | Resolved.Changed(_, Some(_), _), candidate) => candidate.map(_.index).toList
      case (Resolved.Changed(_, None, _), _) => List.empty
    }.toArray
    val isKept             = new Array[Boolean](oldChildren.length)
    kept.foreach(index => isKept(index) = true)
    val removed            =
      if (kept.length === oldChildren.length)
        List.empty
      else
        oldChildren.filterNot(child => isKept(child.index)).map(_.rendered)
    val removals           = removed.flatMap { child =>
      List(Command.RemoveChild(parent, child.id), Command.RemoveNode(child.id))
    }
    // An app with no image and no text field needs no walk through the removed nodes.
    val released           = if (out.images.isEmpty && out.fields.isEmpty) out else release(removed, out)
    val moves              = Moves.toSort(ranks(kept, isKept)).map { move =>
      Command.MoveChild(parent, ChildIndex.unsafeFrom(move.from), ChildIndex.unsafeFrom(move.to))
    }
    val (nextId, children) = resolved.zipWithIndex.mapAccumulate(out.nextId) {
      case (nextId, ((Resolved.Reused(rendered), _), _)) => (nextId, Planned.Done(rendered))
      case (nextId, ((Resolved.Changed(core, Some(node), layers), _), _)) =>
        (nextId, Planned.Visit(node.id, core, node.some, none, layers))
      case (nextId, ((Resolved.Changed(core, None, layers), _), index)) =>
        (nextId + 1L, Planned.Visit(NodeId(nextId), core, none, Place(parent, index).some, layers))
    }
    ChildPlan(
      matching.keys,
      children,
      released
        .add(removals)
        .add(moves)
        .copy(nextId = nextId, errors = matching.errors reverse_::: out.errors),
    )
  }

  /** Changes the old indexes of the children that stay to their indexes after the removals. */
  private def ranks(kept: Array[Int], isKept: Array[Boolean]): Array[Int] =
    if (kept.length === isKept.length) {
      kept
    } else {
      val before = isKept.scanLeft(0)((count, keeps) => if (keeps) count + 1 else count)
      kept.map(before(_))
    }

  /** For each new child, its key and the old child at its place. */
  final private case class Matching(keys: List[ChildKey], old: List[Option[OldChild]], errors: List[RuntimeError])

  private def matchChildren[Msg](
    parent: NodeId,
    old: List[OldChild],
    oldKeys: List[ChildKey],
    elements: List[Peeled[Msg]],
  ): Matching =
    if (oldKeys.isEmpty && elements.forall(_.key.isEmpty))
      Matching(List.empty, elements.zipAll(old.map(_.some), none, none).map { case (_, child) => child }, List.empty)
    else if (hasSameKeys(oldKeys, elements))
      Matching(oldKeys, old.map(_.some), List.empty)
    else
      matchByKey(parent, old, oldKeys, elements)

  @tailrec
  private def hasSameKeys[Msg](oldKeys: List[ChildKey], elements: List[Peeled[Msg]]): Boolean =
    (oldKeys, elements) match {
      case (Nil, Nil) => true
      case (oldKey :: restKeys, element :: rest) =>
        oldKey.declared === element.key && hasSameKeys(restKeys, rest)
      case (Nil, _ :: _) | (_ :: _, Nil) => false
    }

  private def matchByKey[Msg](
    parent: NodeId,
    old: List[OldChild],
    oldKeys: List[ChildKey],
    elements: List[Peeled[Msg]],
  ): Matching = {
    val oldWithKeys = if (oldKeys.isEmpty) old.map((ChildKey.Absent, _)) else oldKeys.zip(old)
    val byKey       = oldWithKeys.collect { case (ChildKey.Unique(key), child) => (key, child) }.toMap
    val byPosition  = oldWithKeys.collect { case (ChildKey.Absent | ChildKey.Duplicate(_), child) => child }

    val (_, keys) = elements.mapAccumulate(Set.empty[Key]) {
      case (seen, element) =>
        element.key match {
          case Some(key) if seen.contains(key) => (seen, ChildKey.Duplicate(key))
          case Some(key) => (seen + key, ChildKey.Unique(key))
          case None => (seen, ChildKey.Absent)
        }
    }

    val (_, matched) = keys.mapAccumulate(byPosition) {
      case (waiting, ChildKey.Unique(key)) => (waiting, byKey.get(key))
      case (waiting, ChildKey.Absent | ChildKey.Duplicate(_)) => (waiting.drop(1), waiting.headOption)
    }

    val reported = duplicates(oldKeys)
    val errors   = duplicates(keys).filterNot(reported.contains).map(RuntimeError.DuplicateKey(parent, _))
    Matching(keys, matched, errors)
  }

  private def duplicates(keys: List[ChildKey]): List[Key] =
    keys.collect { case ChildKey.Duplicate(key) => key }.distinct

}
