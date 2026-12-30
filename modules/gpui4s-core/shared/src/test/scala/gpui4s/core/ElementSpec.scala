package gpui4s.core

import cats.Functor
import cats.syntax.all.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object ElementSpec extends Properties {

  override def tests: List[Test] = List(
    property("Functor[Element]: map(identity) changes nothing", testIdentity),
    property("Functor[Element]: 2 maps are equal to 1 map of the composed function", testComposition),
    property("the extension method map is equal to the one of Functor", testMapMethod),
    example("onClick replaces the handler, and children are added at the end", testBuilder),
    property("each handler method sets its own handler and gives it the event", testHandlers),
    example("onAction adds an action, replaces the message of the same one, and works through map", testActions),
    example("a shortcut has the keys that its methods add", testShortcut),
    property("focusable, tabIndex and trackFocus change only the focus of the element", testFocus),
    example("button is a div with a text and no style", testButton),
    property("img and svg keep their image when a method changes another part", testImages),
    example("a text field can have the focus, and its methods change only their part", testTextField),
    property("objectFit and grayscale change only the style of the image", testImageStyle),
    property("the bytes of an image are a copy, and 2 images with the same bytes are equal", testImageBytes),
    example("key puts a number or a text around the element", testKey),
    example("memo keeps the dependency and does not call render", testMemo),
    example("2 calls of memo have 2 places, and 1 call has 1 place", testMemoSite),
    example("a generic function with memo needs a MemoSite", testGenericMemo),
    example("the functions for a drawing give the numbers of the app", testPaint),
    example("a number of a drawing that is not finite counts as 0", testFinite),
    example("a virtual list calls its functions only for the rows that the runtime wants", testVirtualList),
  )

  /** What the runtime can see of an element. Functions cannot be compared, so this has their results for some events. */
  enum Observed {

    /** @param results what each handler gives, for each of the events */
    case Div(
      styles: StateStyles,
      results: List[List[Option[Option[Int]]]],
      focus: FocusOptions,
      children: List[Observed],
    )
    case Text(content: String)
    case Image(
      styles: StateStyles,
      results: List[List[Option[Option[Int]]]],
      focus: FocusOptions,
      content: Either[ImageBytes, (ImageSource, ImageStyle)],
    )
    case Field(
      styles: StateStyles,
      results: List[List[Option[Option[Int]]]],
      focus: FocusOptions,
      content: String,
      placeholder: String,
    )
    case VirtualList(
      styles: StateStyles,
      results: List[List[Option[Option[Int]]]],
      focus: FocusOptions,
      rowHeight: AbsoluteLength,
      keys: List[Key],
      rows: List[Observed],
    )
    case Canvas(
      styles: StateStyles,
      results: List[List[Option[Option[Int]]]],
      focus: FocusOptions,
      drawing: List[Paint],
    )
  }

  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  private def observe(element: Element[Int], events: List[CoreGens.NodeEvents]): Observed = {
    def go[A](element: Element[A], toMsg: A => Int): Observed = element match {
      case Element.Div(styles, handlers, focus, children) =>
        val results = events.map(_.resultsOf(handlers).map(_.map(_.map(toMsg))))
        Observed.Div(styles, results, focus, children.map(go(_, toMsg)))
      case Element.Text(content) => Observed.Text(content)
      case Element.Img(styles, handlers, focus, source, style) =>
        Observed.Image(
          styles,
          events.map(_.resultsOf(handlers).map(_.map(_.map(toMsg)))),
          focus,
          Right((source, style))
        )
      case Element.Svg(styles, handlers, focus, data) =>
        Observed.Image(styles, events.map(_.resultsOf(handlers).map(_.map(_.map(toMsg)))), focus, Left(data))
      case Element.TextField(styles, handlers, focus, content, placeholder) =>
        val results = events.map(_.resultsOf(handlers).map(_.map(_.map(toMsg))))
        Observed.Field(styles, results, focus, content, placeholder)
      case Element.VirtualList(styles, handlers, focus, rowHeight, rows) =>
        val results = events.map(_.resultsOf(handlers).map(_.map(_.map(toMsg))))
        val indexes = (0 until rows.count).toList
        Observed.VirtualList(
          styles,
          results,
          focus,
          rowHeight,
          indexes.map(rows.keyAt),
          indexes.map(index => go(rows.elementAt(index), toMsg)),
        )
      case Element.Canvas(styles, handlers, focus, draw) =>
        val results = events.map(_.resultsOf(handlers).map(_.map(_.map(toMsg))))
        Observed.Canvas(styles, results, focus, draw(CanvasSize(30f, 20f)))
      case Element.Mapped(inner, f) => go(inner, f.andThen(toMsg))
      case Element.Keyed(_, inner) => go(inner, toMsg)
      case Element.Memo(_, dependency, _, render) => go(render(dependency), toMsg)
    }
    go(element, identity)
  }

  private def genEvents: Gen[List[CoreGens.NodeEvents]] = Gen.list(CoreGens.genNodeEvents, Range.linear(1, 5))

  private val noHandlers: List[Option[Option[Int]]] =
    List.fill(12 + CoreGens.Actions.length + CoreGens.DragTypes.length)(None)

  def testTextField: Result = {
    val plain = textField("a")
    val field = plain.placeholder("Name").w(10.px).onBlur(1).onTextChanged(_.length)
    val none  = field.onTextChangedWith(_ => None)
    Result.all(
      List(
        plain.focusOptions ==== FocusOptions(Focusability.TabStop(0), None),
        Result.assert(plain.handlers.isEmpty),
        (field.content, field.placeholderText) ==== (("a", "Name")),
        field.styles.base.width ==== Style.empty.w(10.px).width,
        field.handlers.blur ==== Some(1),
        field.handlers.textChanged.map(_("abc")) ==== Some(Some(3)),
        Result.assert(!Handlers.none.copy(textChanged = field.handlers.textChanged).isEmpty),
        none.handlers.textChanged.map(_("abc")) ==== Some(None),
      )
    )
  }

  private val red: Color = Color.rgb(0xff0000)

  private def at(x: Int, y: Int): Position = Position(x.px, y.px)

  def testPaint: Result = {
    val path = Path
      .from(1f, 2f)
      .lineTo(3f, 4f)
      .curveTo(5f, 6f, 7f, 8f)
      .cubicTo(1f, 2f, 3f, 4f, 5f, 6f)
      .arcTo(9f, 8f, 7f, ArcSize.Large, ArcDirection.Counterclockwise)
      .moveTo(0f, 0f)
      .close
    Result.all(
      List(
        path.steps.toList ==== List(
          PathStep.MoveTo(at(1, 2)),
          PathStep.LineTo(at(3, 4)),
          PathStep.CurveTo(at(5, 6), at(7, 8)),
          PathStep.CubicTo(at(1, 2), at(3, 4), at(5, 6)),
          PathStep.ArcTo(at(9, 8), 7.px, ArcSize.Large, ArcDirection.Counterclockwise),
          PathStep.MoveTo(at(0, 0)),
          PathStep.Close,
        ),
        Path.line(1f, 2f, 3f, 4f) ==== Path.from(1f, 2f).lineTo(3f, 4f),
        Path.circle(10f, 10f, 5f).steps.collect { case PathStep.ArcTo(end, radius, _, _) => (end, radius) }.toList ====
          List((at(15, 10), 5.px), (at(5, 10), 5.px)),
        Paint.rect(1f, 2f, 3f, 4f).bg(red).rounded(5f).border(6f, red) ====
          Paint.Rectangle(at(1, 2), 3.px, 4.px, 5.px, Some(red), Some(PaintBorder(6.px, red))),
        Paint.fill(path, red) ==== Paint.Fill(path, red),
        Paint.stroke(path, 2f, red) ==== Paint.Stroke(path, 2.px, red),
        Paint.text("a", 1f, 2f) ==== Paint.Text("a", at(1, 2), TextAlign.Start, None, None),
        Paint.text("a", 1f, 2f).center.textSize(2.rems).textColor(red) ====
          Paint.Text("a", at(1, 2), TextAlign.Center, Some(AbsoluteLength.InRems(2.rems)), Some(red)),
        Paint.text("a", 1f, 2f).end.align ==== TextAlign.End,
      )
    )
  }

  def testFinite: Result = {
    val zero = 0.px
    Result.all(
      List(Float.NaN, Float.PositiveInfinity, Float.NegativeInfinity).map { number =>
        Paint.rect(number, number, number, number).rounded(number) ====
          Paint.Rectangle(Position(zero, zero), zero, zero, zero, None, None)
      } ::: List(
        Paint.rect(-1f, -2f, -3f, -4f) ==== Paint.Rectangle(at(-1, -2), zero, zero, zero, None, None),
        Paint.stroke(Path.from(0f, 0f), -1f, red) ==== Paint.Stroke(Path.from(0f, 0f), zero, red),
      )
    )
  }

  def testVirtualList: Result = {
    val calls  = new java.util.concurrent.atomic.AtomicInteger(0)
    val people = Vector.tabulate(1000)(n => RowId(n.toLong * 2L))
    val list   = virtualList(people, 1.rems)(identity) { person =>
      val _ = calls.incrementAndGet()
      button(person.value.show).onClick(person.value.toInt)
    }.h(100.px).onBlur(1)
    val before = calls.get
    val row    = observe(list.rows.elementAt(7), List.empty)
    val mapped = list.rows.map(_ + 1).elementAt(3)
    Result.all(
      List(
        before ==== 0,
        list.rows.count ==== 1000,
        list.rowHeight ==== AbsoluteLength.InRems(1.rems),
        list.rows.keyAt(7) ==== Key.Number(14L),
        row ==== observe(button("14").onClick(14), List.empty),
        observe(mapped, List.empty) ==== observe(button("6"), List.empty),
        // The first look at the row 7 and at the row 3.
        calls.get ==== 2,
        list.styles.base.height ==== Style.empty.h(100.px).height,
        list.handlers.blur ==== Some(1),
      )
    )
  }

  def testIdentity: Property =
    for {
      element <- CoreGens.genElement(3).log("element")
      events  <- genEvents.log("events")
    } yield observe(Functor[Element].map(element)(identity), events) ==== observe(element, events)

  def testComposition: Property =
    for {
      element <- CoreGens.genElement(3).log("element")
      events  <- genEvents.log("events")
      a       <- Gen.int(Range.linear(-10, 10)).log("a")
      b       <- Gen.int(Range.linear(-10, 10)).log("b")
    } yield {
      val f = (n: Int) => n + a
      val g = (n: Int) => n * b
      observe(Functor[Element].map(Functor[Element].map(element)(f))(g), events) ====
        observe(Functor[Element].map(element)(f.andThen(g)), events)
    }

  def testMapMethod: Property =
    for {
      element <- CoreGens.genElement(2).log("element")
      events  <- genEvents.log("events")
    } yield Result.all(
      List(
        observe(element.map(_ * 3), events) ==== observe(Functor[Element].map(element)(_ * 3), events),
        observe(div.onClick(1).map(_ * 3), events) ==== observe(div.onClick(3), events),
      )
    )

  def testBuilder: Result = {
    val element = div.onClick(1)(text("a")).flex(text("b"), div).onClick(2)
    observe(element, List(CoreGens.NodeEvents.simple)) ====
      Observed.Div(
        StateStyles.empty.copy(base = Style.empty.flex),
        List(noHandlers.patch(0, List(Some(Some(2))), 1)),
        FocusOptions.none,
        List(
          Observed.Text("a"),
          Observed.Text("b"),
          Observed.Div(StateStyles.empty, List(noHandlers), FocusOptions.none, List.empty),
        ),
      )
  }

  def testActions: Result = {
    val save    = Action("save")
    val open    = Action("open")
    val element = div.onAction(save, 1).onAction(open, 2).onAction(save, 3).onClick(4)
    Result.all(
      List(
        element.handlers.actions ==== Map(save -> 3, open -> 2),
        element.handlers.map(_ + 1).actions ==== Map(save -> 4, open -> 3),
        element.handlers.click.isDefined ==== true,
        // An element that only handles an action has a handler.
        Result.assert(!div.onAction(save, 1).handlers.isEmpty),
        textField("").onAction(save, 1).handlers.actions ==== Map(save -> 1),
      )
    )
  }

  def testShortcut: Result = {
    val key = KeyName("s")
    Result.all(
      List(
        Shortcut.key(key) ==== Shortcut(key, Set.empty),
        Shortcut.secondary(key) ==== Shortcut(key, Set(ShortcutKey.Secondary)),
        Shortcut.key(key).shift.alt.control.holding(ShortcutKey.Function) ====
          Shortcut(key, Set(ShortcutKey.Shift, ShortcutKey.Alt, ShortcutKey.Control, ShortcutKey.Function)),
        Shortcut.secondary(key).shift.shift.modifiers.size ==== 2,
      )
    )
  }

  /** Each method sets its own handler, gives it the event, and keeps the other handlers. */
  def testHandlers: Property =
    for {
      events  <- CoreGens.genNodeEvents.log("events")
      element <- CoreGens.genDiv(1).log("element")
    } yield {
      def changed(place: Int, change: Element.Div[Int] => Element.Div[Int], expected: Option[Int]): Result =
        element match {
          case before @ Element.Div(styles, handlers, focus, children) =>
            val after = change(before)
            Result.all(
              List(
                events.resultsOf(after.handlers) ==== events.resultsOf(handlers).patch(place, List(Some(expected)), 1),
                after.styles ==== styles,
                after.focusOptions ==== focus,
                after.children.length ==== children.length,
              )
            )
          case Element.Text(_) | Element.Mapped(_, _) | Element.Keyed(_, _) | Element.Memo(_, _, _, _) |
               Element.Img(_, _, _, _, _) | Element.Svg(_, _, _, _) | Element.TextField(_, _, _, _, _) |
               Element.VirtualList(_, _, _, _, _) | Element.Canvas(_, _, _, _) =>
            Result.failure
        }
      val isLeftDown = events.mouseDown.button === MouseButton.Left
      def isEnter(keystroke: Keystroke): Boolean                                                           =
        keystroke.key.value === "enter" && keystroke.modifiers.isEmpty
      val isLeftUp = events.mouseUp.button === MouseButton.Left
      Result.all(
        List(
          changed(0, _.onClick(7), Some(7)),
          changed(0, _.onClickWith(event => Option.when(event === events.click)(7)), Some(7)),
          changed(0, _.onClickWith(_ => None), None),
          changed(1, _.onMouseDown(MouseButton.Left, 7), Option.when(isLeftDown)(7)),
          changed(1, _.onMouseDownWith(event => Option.when(event === events.mouseDown)(7)), Some(7)),
          changed(2, _.onMouseUp(MouseButton.Left, 7), Option.when(isLeftUp)(7)),
          changed(2, _.onMouseUpWith(event => Option.when(event === events.mouseUp)(7)), Some(7)),
          changed(3, _.onMouseMove(event => if (event === events.mouseMove) 7 else 8), Some(7)),
          changed(3, _.onMouseMoveWith(_ => None), None),
          changed(4, _.onHover(event => if (event === events.hover) 7 else 8), Some(7)),
          changed(4, _.onHoverWith(_ => None), None),
          changed(5, _.onScroll(event => if (event === events.scroll) 7 else 8), Some(7)),
          changed(5, _.onScrollWith(_ => None), None),
          changed(6, _.onKeyDown(KeyName.Enter, 7), Option.when(isEnter(events.keyDown.keystroke))(7)),
          changed(6, _.onKeyDownWith(event => Option.when(event === events.keyDown)(7)), Some(7)),
          changed(7, _.onKeyUp(KeyName.Enter, 7), Option.when(isEnter(events.keyUp.keystroke))(7)),
          changed(7, _.onKeyUpWith(event => Option.when(event === events.keyUp)(7)), Some(7)),
          changed(8, _.onFocus(7), Some(7)),
          changed(9, _.onBlur(7), Some(7)),
        )
      )
    }

  def testButton: Result =
    observe(button("+"), List.empty) ====
      Observed.Div(StateStyles.empty, List.empty, FocusOptions.none, List(Observed.Text("+")))

  def testFocus: Property =
    for {
      element <- CoreGens.genDiv(1).log("element")
      index   <- Gen.int(Range.linearFrom(0, -10, 10)).log("index")
    } yield {
      val handle                                                                      = FocusHandle(Key("a"))
      def changed(change: Element.Div[Int] => Element.Div[Int]): Option[FocusOptions] = element match {
        case before @ Element.Div(_, _, _, _) => change(before).focusOptions.some
        case Element.Text(_) | Element.Mapped(_, _) | Element.Keyed(_, _) | Element.Memo(_, _, _, _) |
             Element.Img(_, _, _, _, _) | Element.Svg(_, _, _, _) | Element.TextField(_, _, _, _, _) |
             Element.VirtualList(_, _, _, _, _) | Element.Canvas(_, _, _, _) =>
          none
      }
      val before                                                                      = changed(identity)
      val focusable = before.map(_.focusability match {
        case Focusability.NotFocusable => Focusability.Focusable
        case other @ (Focusability.Focusable | Focusability.TabStop(_)) => other
      })
      Result.all(
        List(
          changed(_.focusable) ==== before.zip(focusable).map {
            case (options, focusability) => options.copy(focusability = focusability)
          },
          changed(_.tabIndex(index)) ==== before.map(_.copy(focusability = Focusability.TabStop(index))),
          changed(_.trackFocus(handle)) ==== focusable.map(FocusOptions(_, Some(handle))),
          // The place in the tab order does not depend on the order of the methods.
          changed(_.trackFocus(handle).tabIndex(index)) ==== changed(_.tabIndex(index).trackFocus(handle)),
          FocusHandle.of(3) ==== FocusHandle(Key.Number(3L)),
        )
      )
    }

  /** Each kind of element gets the same style, handler and focus as a `div`. */
  def testImages: Property =
    for {
      img   <- CoreGens.genImg.log("img")
      svg   <- CoreGens.genSvg.log("svg")
      style <- CoreGens.genStyle.log("style")
    } yield {
      val changedImg                                       = img.withStyle(style).hover(style).onClick(7).tabIndex(3)
      val changedSvg                                       = svg.withStyle(style).hover(style).onClick(7).tabIndex(3)
      def expectedStyles(styles: StateStyles): StateStyles =
        styles.copy(base = styles.base |+| style, hover = styles.hover |+| style)
      def clicked(handlers: Handlers[Int]): Option[Option[Int]] =
        handlers.click.map(_(ClickEvent(ClickSource.Mouse, Position(1.px, 1.px), Set.empty, ClickCount(1))))
      Result.all(
        List(
          changedImg.source ==== img.source,
          changedImg.imageStyle ==== img.imageStyle,
          changedImg.styles ==== expectedStyles(img.styles),
          clicked(changedImg.handlers) ==== Some(Some(7)),
          changedImg.focusOptions ==== img.focusOptions.tabStop(3),
          changedSvg.data ==== svg.data,
          changedSvg.styles ==== expectedStyles(svg.styles),
          clicked(changedSvg.handlers) ==== Some(Some(7)),
          changedSvg.focusOptions ==== svg.focusOptions.tabStop(3),
        )
      )
    }

  def testImageStyle: Property =
    for {
      element   <- CoreGens.genImg.log("element")
      objectFit <- CoreGens.genOf(ObjectFit.values).log("objectFit")
    } yield {
      val changed = element.objectFit(objectFit).grayscale
      Result.all(
        List(
          changed.imageStyle ==== ImageStyle(objectFit, ImageColors.Grayscale),
          element.objectFit(objectFit).imageStyle ==== element.imageStyle.copy(objectFit = objectFit),
          changed.source ==== element.source,
          changed.styles ==== element.styles,
          changed.focusOptions ==== element.focusOptions,
          CoreGens.NodeEvents.simple.resultsOf(changed.handlers) ====
            CoreGens.NodeEvents.simple.resultsOf(element.handlers),
          img(element.source).imageStyle ==== ImageStyle(ObjectFit.Contain, ImageColors.Original),
        )
      )
    }

  def testImageBytes: Property =
    for {
      bytes <- Gen.bytes(Range.linear(1, 100)).log("bytes")
      at    <- Gen.int(Range.constant(0, 99)).log("at")
    } yield {
      val source = bytes.clone()
      val image  = ImageBytes(source)
      val index  = at % bytes.length
      source(index) = (source(index) + 1).toByte
      image.toArray(index) = 0.toByte
      Result.all(
        List(
          image.toArray.toList ==== bytes.toList,
          image.length ==== bytes.length,
          image ==== ImageBytes(bytes),
          image.hashCode ==== ImageBytes(bytes).hashCode,
          Result.assert(image =!= ImageBytes(source)),
          ImageBytes.ofText("é").toArray.toList ==== List(0xc3.toByte, 0xa9.toByte),
        )
      )
    }

  private def keyOf(element: Element[Int]): Option[Key] = element match {
    case Element.Keyed(key, _) => key.some
    case Element.Div(_, _, _, _) | Element.Text(_) | Element.Mapped(_, _) | Element.Memo(_, _, _, _) |
         Element.Img(_, _, _, _, _) | Element.Svg(_, _, _, _) | Element.TextField(_, _, _, _, _) |
         Element.VirtualList(_, _, _, _, _) | Element.Canvas(_, _, _, _) =>
      none
  }

  final case class RowId(value: Long)
  given toKeyRowId: ToKey[RowId] with {
    override def toKey(a: RowId): Key = Key.Number(a.value)
  }

  def testKey: Result = Result.all(
    List(
      keyOf(div.key(3)) ==== Some(Key.Number(3L)),
      keyOf(text("a").key(4L)) ==== Some(Key.Number(4L)),
      keyOf(div.onClick(1).key(Key("header"))) ==== Key.from("header").toOption,
      keyOf(div.key(RowId(5L))) ==== Some(Key.Number(5L)),
      Result.assert(!scala.compiletime.testing.typeChecks("""div.key(1).flex""")).log("a style after the key"),
      Result.assert(!scala.compiletime.testing.typeChecks("""div.key("a")""")).log("a String as a key"),
    )
  )

  private def siteOf(element: Element[Int]): Option[MemoSite[?]] = element match {
    case Element.Memo(site, _, _, _) => site.some
    case Element.Div(_, _, _, _) | Element.Text(_) | Element.Mapped(_, _) | Element.Keyed(_, _) |
         Element.Img(_, _, _, _, _) | Element.Svg(_, _, _, _) | Element.TextField(_, _, _, _, _) |
         Element.VirtualList(_, _, _, _, _) | Element.Canvas(_, _, _, _) =>
      none
  }

  def testMemo: Result = {
    val calls   = new java.util.concurrent.atomic.AtomicInteger(0)
    val element = memo(7) { n =>
      val _ = calls.incrementAndGet()
      button(n.show).onClick(n)
    }
    val before  = calls.get
    Result.all(
      List(
        before ==== 0,
        observe(element, List.empty) ==== observe(button("7").onClick(7), List.empty),
        calls.get ==== 1,
      )
    )
  }

  private def samePlace(a: Element[Int], b: Element[Int]): Option[Boolean] =
    (siteOf(a), siteOf(b)).mapN(_.isSamePlace(_))

  def testMemoSite: Result = {
    def row(n: Int): Element[Int] = memo(n)(n => text(n.show))
    Result.all(
      List(
        samePlace(row(1), row(2)) ==== Some(true),
        samePlace(memo(1)(n => text(n.show)), memo(1)(n => text(n.show))) ==== Some(false),
      )
    )
  }

  private def generic[A](a: A)(using cats.Eq[A], MemoSite[A]): Element[Int] = memo(a)(_ => text("generic"))

  def testGenericMemo: Result = Result.all(
    List(
      samePlace(generic(1), generic("a")) ==== Some(false),
      // The same function with a `MemoSite` compiles, so the 2 checks after it fail only because of the missing one.
      Result
        .assert(
          scala
            .compiletime
            .testing
            .typeChecks("def f[A](a: A)(using cats.Eq[A], MemoSite[A]): Element[Int] = memo(a)(_ => text(\"a\"))")
        )
        .log("a memo with a MemoSite"),
      Result
        .assert(
          !scala
            .compiletime
            .testing
            .typeChecks("def f[A](a: A)(using cats.Eq[A]): Element[Int] = memo(a)(_ => text(\"a\"))")
        )
        .log("a memo of a type parameter without a MemoSite"),
      Result
        .assert(
          !scala
            .compiletime
            .testing
            .typeChecks("def f[A](a: List[A])(using cats.Eq[A]): Element[Int] = memo(a)(_ => text(\"a\"))")
        )
        .log("a memo of a list of a type parameter without a MemoSite"),
    )
  )

}
