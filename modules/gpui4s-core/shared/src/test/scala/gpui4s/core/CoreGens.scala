package gpui4s.core

import cats.Eq
import cats.derived.*
import cats.syntax.all.*
import hedgehog.*
import hedgehog.core.Seed

/** Generators for the types of `gpui4s-core`. The tests of the other modules use them too.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object CoreGens {

  def genFinite: Gen[Float] =
    Gen.frequency1(
      8 -> Gen
        .int(Range.linearFrom(0, Int.MinValue, Int.MaxValue))
        .map(java.lang.Float.intBitsToFloat)
        .map(value => if (value.isNaN || value.isInfinite) 1f else value),
      1 -> Gen.element1(0f, -0f, Float.MaxValue, Float.MinValue, Float.MinPositiveValue),
    )

  def genPixels: Gen[Pixels]     = genFinite.map(Pixels.unsafeFrom)
  def genFactor: Gen[FlexFactor] = genFinite.map(value => FlexFactor.unsafeFrom(Math.abs(value)))
  def genOpacity: Gen[Opacity]   = Gen.double(Range.linearFrac(0d, 1d)).map(value => Opacity.unsafeFrom(value.toFloat))
  def genLines: Gen[Lines]       = genFinite.map(Lines.unsafeFrom)
  def genFraction: Gen[Fraction] = genFinite.map(Fraction.unsafeFrom)
  def genChannel: Gen[ColorChannel] = Gen.int(Range.linear(0, 255)).map(ColorChannel.unsafeFrom)

  /** Text with characters of 1 to 4 bytes in UTF-8. */
  def genText: Gen[String] =
    Gen
      .list(
        Gen.choice1(
          Gen.unicode.map(_.toString),
          Gen.alphaNum.map(_.toString),
          Gen.element1("\u0000", "é", "한", "😀"),
        ),
        Range.linear(0, 20),
      )
      .map(_.mkString)

  def genColor: Gen[Color] =
    for {
      red   <- genChannel
      green <- genChannel
      blue  <- genChannel
      alpha <- genChannel
    } yield Color(red, green, blue, alpha)

  def genAbsoluteLength: Gen[AbsoluteLength] =
    Gen.choice1(
      genPixels.map(AbsoluteLength.InPixels(_)),
      genFinite.map(value => AbsoluteLength.InRems(Rems.unsafeFrom(value))),
    )

  def genDefiniteLength: Gen[DefiniteLength] =
    Gen.choice1(
      genAbsoluteLength.map(DefiniteLength.Absolute(_)),
      genFraction.map(DefiniteLength.Relative(_)),
    )

  def genLength: Gen[Length] =
    Gen.frequency1(
      4 -> genDefiniteLength.map(Length.Definite(_)),
      1 -> Gen.constant(Length.Auto),
    )

  def genOf[A](values: Array[A]): Gen[A] =
    Gen.elementUnsafe(values.toList)

  def genClickEvent: Gen[ClickEvent] =
    for {
      source    <- genOf(ClickSource.values)
      position  <- genPosition
      modifiers <- genModifiers
      count     <- genClickCount
    } yield ClickEvent(source, position, modifiers, count)

  def genPosition: Gen[Position] =
    for {
      x <- genPixels
      y <- genPixels
    } yield Position(x, y)

  def genModifiers: Gen[Set[ModifierKey]] = Gen.list(genOf(ModifierKey.values), Range.linear(0, 5)).map(_.toSet)

  def genClickCount: Gen[ClickCount] = Gen.int(Range.linear(0, Int.MaxValue)).map(ClickCount.unsafeFrom)

  def genMouseDownEvent: Gen[MouseDownEvent] =
    for {
      button    <- genOf(MouseButton.values)
      position  <- genPosition
      modifiers <- genModifiers
      count     <- genClickCount
    } yield MouseDownEvent(button, position, modifiers, count)

  def genMouseMoveEvent: Gen[MouseMoveEvent] =
    for {
      position  <- genPosition
      pressed   <- genOf(MouseButton.values).option
      modifiers <- genModifiers
    } yield MouseMoveEvent(position, pressed, modifiers)

  def genScrollDelta: Gen[ScrollDelta] =
    Gen.choice1(
      for {
        x <- genPixels
        y <- genPixels
      } yield ScrollDelta.InPixels(x, y),
      for {
        x <- genLines
        y <- genLines
      } yield ScrollDelta.InLines(x, y),
    )

  def genScrollEvent: Gen[ScrollEvent] =
    for {
      position  <- genPosition
      delta     <- genScrollDelta
      modifiers <- genModifiers
    } yield ScrollEvent(position, delta, modifiers)

  /** Half of the keys are the ones that a test looks for. */
  def genKeystroke: Gen[Keystroke] =
    for {
      key       <- Gen.choice1(Gen.element1(KeyName.Enter, KeyName.Up), genText.map(KeyName(_)))
      char      <- genText.option
      modifiers <- Gen.choice1(Gen.constant(Set.empty[ModifierKey]), genModifiers)
    } yield Keystroke(key, char, modifiers)

  def genKeyDownEvent: Gen[KeyDownEvent] =
    for {
      keystroke <- genKeystroke
      press     <- genOf(KeyPress.values)
    } yield KeyDownEvent(keystroke, press)

  def genFocusability: Gen[Focusability] =
    Gen.choice1(
      Gen.constant(Focusability.NotFocusable),
      Gen.constant(Focusability.Focusable),
      Gen.int(Range.linearFrom(0, Int.MinValue, Int.MaxValue)).map(Focusability.TabStop(_)),
    )

  def genFocusOptions: Gen[FocusOptions] =
    for {
      focusability <- genFocusability
      handle       <- genKey.map(FocusHandle(_)).option
    } yield {
      val options = FocusOptions(focusability, none)
      handle.fold(options)(options.tracked)
    }

  /** One event of each kind. Functions cannot be compared, so a test compares what handlers give for these events. */
  final case class NodeEvents(
    click: ClickEvent,
    mouseDown: MouseDownEvent,
    mouseUp: MouseUpEvent,
    mouseMove: MouseMoveEvent,
    hover: HoverEvent,
    scroll: ScrollEvent,
    keyDown: KeyDownEvent,
    keyUp: KeyUpEvent,
    text: String,
  ) {

    /** The result of each handler, in the order of the fields. The outer `None` means that there is no handler. */
    def resultsOf[A](handlers: Handlers[A]): List[Option[Option[A]]] = List(
      handlers.click.map(_(click)),
      handlers.mouseDown.map(_(mouseDown)),
      handlers.mouseUp.map(_(mouseUp)),
      handlers.mouseMove.map(_(mouseMove)),
      handlers.hover.map(_(hover)),
      handlers.scroll.map(_(scroll)),
      handlers.keyDown.map(_(keyDown)),
      handlers.keyUp.map(_(keyUp)),
      handlers.focus.map(_.some),
      handlers.blur.map(_.some),
      handlers.textChanged.map(_(text)),
      handlers.dismiss.map(_.some),
    ) ::: Actions.map(action => handlers.actions.get(action).map(_.some)) ::: DragTypes.map { kind =>
      handlers.drops.find(_.dragType.isSame(kind)).map(_.accept(DragSource(kind, 1), NodeEvents.drop).flatten)
    }
  }
  object NodeEvents {
    private val at: Position = Position(Pixels(1f), Pixels(2f))

    val drop: DropEvent = DropEvent(at, Bounds(at, Pixels(3f), Pixels(4f)), Set.empty)

    val simple: NodeEvents = NodeEvents(
      ClickEvent(ClickSource.Mouse, at, Set.empty, ClickCount(1)),
      MouseDownEvent(MouseButton.Left, at, Set.empty, ClickCount(1)),
      MouseUpEvent(MouseButton.Left, at, Set.empty, ClickCount(1)),
      MouseMoveEvent(at, none, Set.empty),
      HoverEvent.Entered,
      ScrollEvent(at, ScrollDelta.InPixels(Pixels(0f), Pixels(-1f)), Set.empty),
      KeyDownEvent(Keystroke(KeyName("a"), "A".some, Set(ModifierKey.Shift)), KeyPress.New),
      KeyUpEvent(Keystroke(KeyName.Enter, none, Set.empty)),
      "typed",
    )
  }

  def genNodeEvents: Gen[NodeEvents] =
    for {
      click  <- genClickEvent
      down   <- genMouseDownEvent
      up     <- genMouseDownEvent
      move   <- genMouseMoveEvent
      hover  <- genOf(HoverEvent.values)
      scroll <- genScrollEvent
      key    <- genKeyDownEvent
      keyUp  <- genKeystroke.map(KeyUpEvent(_))
      text   <- genText
    } yield NodeEvents(
      click,
      down,
      MouseUpEvent(up.button, up.position, up.modifiers, up.count),
      move,
      hover,
      scroll,
      key,
      keyUp,
      text,
    )

  /** Sets one property to a random value. There is one generator for each field of [[Style]]. */
  val genSetters: List[Gen[Style => Style]] = List(
    genOf(Display.values).map(value => style => style.copy(display = value.some)),
    genOf(FlexDirection.values).map(value => style => style.copy(flexDirection = value.some)),
    genOf(FlexWrap.values).map(value => style => style.copy(flexWrapValue = value.some)),
    genFactor.map(value => style => style.copy(flexGrowValue = value.some)),
    genFactor.map(value => style => style.copy(flexShrinkValue = value.some)),
    genLength.map(value => style => style.copy(flexBasisValue = value.some)),
    genOf(AlignItems.values).map(value => style => style.copy(alignItems = value.some)),
    genOf(AlignItems.values).map(value => style => style.copy(alignSelf = value.some)),
    genOf(AlignContent.values).map(value => style => style.copy(alignContent = value.some)),
    genOf(AlignContent.values).map(value => style => style.copy(justifyContent = value.some)),
    genLength.map(value => style => style.copy(width = value.some)),
    genLength.map(value => style => style.copy(height = value.some)),
    genLength.map(value => style => style.copy(minWidth = value.some)),
    genLength.map(value => style => style.copy(minHeight = value.some)),
    genLength.map(value => style => style.copy(maxWidth = value.some)),
    genLength.map(value => style => style.copy(maxHeight = value.some)),
    genDefiniteLength.map(value => style => style.copy(paddingTop = value.some)),
    genDefiniteLength.map(value => style => style.copy(paddingRight = value.some)),
    genDefiniteLength.map(value => style => style.copy(paddingBottom = value.some)),
    genDefiniteLength.map(value => style => style.copy(paddingLeft = value.some)),
    genLength.map(value => style => style.copy(marginTop = value.some)),
    genLength.map(value => style => style.copy(marginRight = value.some)),
    genLength.map(value => style => style.copy(marginBottom = value.some)),
    genLength.map(value => style => style.copy(marginLeft = value.some)),
    genDefiniteLength.map(value => style => style.copy(columnGap = value.some)),
    genDefiniteLength.map(value => style => style.copy(rowGap = value.some)),
    genAbsoluteLength.map(value => style => style.copy(borderTopWidth = value.some)),
    genAbsoluteLength.map(value => style => style.copy(borderRightWidth = value.some)),
    genAbsoluteLength.map(value => style => style.copy(borderBottomWidth = value.some)),
    genAbsoluteLength.map(value => style => style.copy(borderLeftWidth = value.some)),
    genAbsoluteLength.map(value => style => style.copy(topLeftRadius = value.some)),
    genAbsoluteLength.map(value => style => style.copy(topRightRadius = value.some)),
    genAbsoluteLength.map(value => style => style.copy(bottomRightRadius = value.some)),
    genAbsoluteLength.map(value => style => style.copy(bottomLeftRadius = value.some)),
    genColor.map(value => style => style.copy(background = value.some)),
    genColor.map(value => style => style.copy(borderColorValue = value.some)),
    genColor.map(value => style => style.copy(textColorValue = value.some)),
    genAbsoluteLength.map(value => style => style.copy(textSizeValue = value.some)),
    genOpacity.map(value => style => style.copy(opacityValue = value.some)),
    genOf(CursorStyle.values).map(value => style => style.copy(cursorValue = value.some)),
    genOf(Overflow.values).map(value => style => style.copy(overflowX = value.some)),
    genOf(Overflow.values).map(value => style => style.copy(overflowY = value.some)),
  )

  /** Different styles often set the same property, because half of the styles use only the first properties. */
  def genStyle: Gen[Style] =
    for {
      count   <- Gen.element1(4, genSetters.length)
      setters <- Gen.list(Gen.elementUnsafe(genSetters.take(count)).flatMap(identity), Range.linear(0, 8))
    } yield setters.foldLeft(Style.empty)((style, set) => set(style))

  /** A style with a value for each property. */
  def genFullStyle: Gen[Style] =
    genSetters.foldLeft(Gen.constant(Style.empty)) { (genStyle, genSetter) =>
      for {
        style <- genStyle
        set   <- genSetter
      } yield set(style)
    }

  /** Few elements have a style for a state. */
  def genStateStyles: Gen[StateStyles] = {
    val genOther = Gen.frequency1(3 -> Gen.constant(Style.empty), 1 -> genStyle)
    for {
      base   <- genStyle
      hover  <- genOther
      active <- genOther
      in     <- genOther
      focus  <- genOther
      seen   <- genOther
      over   <- genOther
      change <- Gen.frequency1(3 -> Gen.constant(none[Transition]), 1 -> genTransition.map(_.some))
      moves  <- Gen.frequency1(3 -> Gen.constant(none[Animation]), 1 -> genAnimation.map(_.some))
    } yield StateStyles(base, hover, active, in, focus, seen, over, Presentation(Layer.InLayout, change, moves))
  }

  def genPlacement: Gen[Placement] =
    Gen.choice1(
      for {
        side      <- genOf(Side.values)
        alignment <- genOf(Alignment.values)
        space     <- genPixels
      } yield Placement.Beside(side, alignment, space),
      for {
        x <- genPixels
        y <- genPixels
      } yield Placement.at(Position(x, y)),
    )

  def genPathStep: Gen[PathStep] =
    Gen.choice1(
      genPosition.map(PathStep.MoveTo(_)),
      genPosition.map(PathStep.LineTo(_)),
      for {
        end     <- genPosition
        control <- genPosition
      } yield PathStep.CurveTo(end, control),
      for {
        end    <- genPosition
        first  <- genPosition
        second <- genPosition
      } yield PathStep.CubicTo(end, first, second),
      for {
        end       <- genPosition
        radius    <- genPixels
        size      <- genOf(ArcSize.values)
        direction <- genOf(ArcDirection.values)
      } yield PathStep.ArcTo(end, radius, size, direction),
      Gen.constant(PathStep.Close),
    )

  def genPath: Gen[Path] = Gen.list(genPathStep, Range.linear(0, 5)).map(steps => Path(steps.toVector))

  def genPaint: Gen[Paint] =
    Gen.choice1(
      for {
        origin     <- genPosition
        width      <- genPixels
        height     <- genPixels
        radius     <- genPixels
        background <- genColor.option
        outline    <- (for {
                        width <- genPixels
                        color <- genColor
                      } yield PaintBorder(width, color)).option
      } yield Paint.Rectangle(origin, width, height, radius, background, outline),
      for {
        path  <- genPath
        color <- genColor
      } yield Paint.Fill(path, color),
      for {
        path  <- genPath
        width <- genPixels
        color <- genColor
      } yield Paint.Stroke(path, width, color),
      for {
        content  <- Gen.string(Gen.unicode, Range.linear(0, 5))
        position <- genPosition
        align    <- genOf(TextAlign.values)
        size     <- genAbsoluteLength.option
        color    <- genColor.option
      } yield Paint.Text(content, position, align, size, color),
    )

  /** The drawing depends on the size, as the one of an app. */
  private def genCanvas: Gen[Element[Int]] =
    for {
      styles   <- genStateStyles
      handlers <- genHandlers
      focus    <- genFocusOptions
      paints   <- Gen.list(genPaint, Range.linear(0, 3))
    } yield new Element.Canvas(
      styles,
      handlers,
      focus,
      size => if (paints.isEmpty) paints else Paint.rect(0f, 0f, size.width, size.height) :: paints,
    )

  def genMillis: Gen[Millis] = Gen.int(Range.linear(0, Int.MaxValue)).map(Millis.unsafeFrom)

  def genTransition: Gen[Transition] =
    for {
      duration <- genMillis
      easing   <- genOf(Easing.values)
    } yield Transition(duration, easing)

  def genAnimation: Gen[Animation] =
    for {
      from     <- genStyle
      to       <- genStyle
      duration <- genMillis
      easing   <- genOf(Easing.values)
      repeat   <- genOf(Repeat.values)
    } yield Animation(from, to, duration, easing, repeat)

  def genLayer: Gen[Layer] =
    Gen.choice1(
      Gen.constant(Layer.InLayout),
      genPlacement.map(Layer.Popup(_)),
      genPlacement.map(Layer.Menu(_)),
      Gen.constant(Layer.Tooltip),
    )

  /** A handler that always gives a message, that uses the event, or that gives no message for some events. */
  private def genHandler[E](number: E => Int, isFirst: E => Boolean): Gen[E => Option[Int]] =
    for {
      n       <- Gen.int(Range.linear(0, 100))
      handler <- Gen.element1[E => Option[Int]](
                   _ => n.some,
                   event => (n + number(event)).some,
                   event => Option.when(isFirst(event))(n),
                 )
    } yield handler

  def genHandlers: Gen[Handlers[Int]] = {
    def some[E](number: E => Int, isFirst: E => Boolean): Gen[Option[E => Option[Int]]] =
      Gen.frequency1(2 -> Gen.constant(none[E => Option[Int]]), 1 -> genHandler(number, isFirst).map(_.some))
    for {
      click     <- some[ClickEvent](_.count.value % 100, _.source === ClickSource.Mouse)
      mouseDown <- some[MouseDownEvent](_.count.value % 100, _.button === MouseButton.Left)
      mouseUp   <- some[MouseUpEvent](_.count.value % 100, _.button === MouseButton.Left)
      mouseMove <- some[MouseMoveEvent](_.modifiers.size, _.pressedButton.isEmpty)
      hover     <- some[HoverEvent](_.ordinal, _ === HoverEvent.Entered)
      scroll    <- some[ScrollEvent](_.modifiers.size, _.modifiers.isEmpty)
      keyDown   <- some[KeyDownEvent](_.keystroke.modifiers.size, _.press === KeyPress.New)
      keyUp     <- some[KeyUpEvent](_.keystroke.modifiers.size, _.keystroke.modifiers.isEmpty)
      focus     <- Gen.int(Range.linear(0, 100)).option
      blur      <- Gen.int(Range.linear(0, 100)).option
      actions   <- genActions
      dismiss   <- Gen.int(Range.linear(0, 100)).option
      drag      <- Gen.frequency1(3 -> Gen.constant(none[DragSource[?]]), 1 -> genDragSource.map(_.some))
      drops     <- genDrops
    } yield Handlers(
      click,
      mouseDown,
      mouseUp,
      mouseMove,
      hover,
      scroll,
      keyDown,
      keyUp,
      focus,
      blur,
      none,
      actions,
      dismiss,
      drag,
      drops
    )
  }

  /** The kinds of things that a person can drag in a random tree. */
  val DragTypes: List[DragType[Int]] = List(DragType("a"), DragType("파일"))

  private def genDragSource: Gen[DragSource[?]] =
    for {
      kind  <- Gen.elementUnsafe(DragTypes)
      value <- Gen.int(Range.linear(0, 100))
    } yield DragSource(kind, value)

  private def genDrop(kind: DragType[Int]): Gen[Option[DropHandler[?, Int]]] =
    Gen.frequency1(
      3 -> Gen.constant(none[DropHandler[?, Int]]),
      1 -> Gen
        .int(Range.linear(0, 100))
        .map(n => DropHandler[Int, Int](kind, (value, _) => Option.when(value < 50)(n + value)).some),
    )

  private def genDrops: Gen[List[DropHandler[?, Int]]] =
    DragTypes.foldLeft(Gen.constant(List.empty[DropHandler[?, Int]])) { (genDrops, kind) =>
      for {
        drops <- genDrops
        drop  <- genDrop(kind)
      } yield drops ::: drop.toList
    }

  /** The actions that a random element handles. */
  val Actions: List[Action] = List("save", "open", "검색").map(Action(_))

  /** Most elements handle no action. */
  private def genActions: Gen[Map[Action, Int]] = Gen.frequency1(
    3 -> Gen.constant(Map.empty[Action, Int]),
    1 -> Gen
      .list(
        for {
          action <- Gen.elementUnsafe(Actions)
          n      <- Gen.int(Range.linear(0, 100))
        } yield (action, n),
        Range.linear(1, 3),
      )
      .map(_.toMap),
  )

  def genShortcut: Gen[Shortcut] =
    for {
      key       <- genText
      modifiers <- Gen.list(genOf(ShortcutKey.values), Range.linear(0, 6))
    } yield Shortcut(KeyName(key), modifiers.toSet)

  def genKeyBinding: Gen[KeyBinding] =
    for {
      shortcut <- genShortcut
      action   <- genText
    } yield KeyBinding(shortcut, Action(action))

  /** With at most 3 levels of submenus. */
  def genMenu: Gen[Menu] = genMenuAt(3)

  private def genMenuAt(depth: Int): Gen[Menu] =
    for {
      title <- genText
      items <- Gen.list(genMenuItem(depth), Range.linear(0, 4))
    } yield Menu(title, items)

  private def genMenuItem(depth: Int): Gen[MenuItem] = {
    val call     = for {
      label  <- genText
      action <- genText
      mark   <- genOf(MenuMark.values)
    } yield MenuItem.Call(label, Action(action), mark)
    val standard = for {
      label   <- genText
      command <- genOf(MenuCommand.values)
    } yield MenuItem.Standard(label, command)
    val lines    = List(Gen.constant(MenuItem.Separator), call, standard)
    if (depth > 0) Gen.choice1(genMenuAt(depth - 1).map(MenuItem.Submenu(_)), lines*)
    else Gen.choice1(call, lines*)
  }

  def genOpenOptions: Gen[OpenOptions] =
    for {
      count <- genOf(PathCount.values)
      label <- genText.option
    } yield OpenOptions(count, label)

  def genFilePath: Gen[FilePath] = genText.map(FilePath(_))

  def genByteCount: Gen[ByteCount] =
    Gen.frequency1(
      4 -> Gen.long(Range.linear(0L, 10000L)).map(ByteCount.unsafeFrom(_)),
      1 -> Gen.element1(0L, Int.MaxValue.toLong, Long.MaxValue).map(ByteCount.unsafeFrom(_)),
    )

  def genPickedFile: Gen[PickedFile] =
    for {
      place <- Gen.choice1(
                 genFilePath.map(FilePlace.Path(_)),
                 for {
                   id   <- Gen.long(Range.linear(0L, Long.MaxValue))
                   name <- genText
                 } yield FilePlace.Browser(FileId(id), name),
               )
      size  <- genByteCount
      kind  <- genOf(FileKind.values)
    } yield PickedFile(place, size, kind)

  def genSaveOptions: Gen[SaveOptions] =
    for {
      folder <- genFilePath.option
      name   <- genText.option
    } yield SaveOptions(folder, name)

  /** If 2 children of one random parent can have the same key. */
  enum SiblingKeys derives Eq {
    case Unique
    case CanRepeat
  }

  /** An element with at most `depth` levels of children. Some elements have a key or are in a memo.
    * The keys of the children of one parent are different.
    */
  def genElement(depth: Int): Gen[Element[Int]] = genElementWith(depth, SiblingKeys.Unique)

  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  def genElementWith(depth: Int, siblingKeys: SiblingKeys): Gen[Element[Int]] = {
    val genText: Gen[Element[Int]] = Gen.string(Gen.alphaNum, Range.linear(0, 5)).map(text)
    if (depth <= 0)
      genText
    else
      Gen.frequency1(
        2 -> genText,
        3 -> genImage,
        2 -> genTextField.map(field => field: Element[Int]),
        5 -> genDivWith(depth, siblingKeys),
        1 -> genVirtualList(depth, siblingKeys),
        1 -> genCanvas,
        1 -> (for {
          element <- genElementWith(depth - 1, siblingKeys)
          n       <- Gen.int(Range.linear(1, 10))
        } yield element.map(_ + n)),
        2 -> genMemo(depth, siblingKeys),
      )
  }

  /** The dependency of a random memo. It decides the whole element, as the rule of `memo` says. */
  final case class MemoPart(depth: Int, siblingKeys: SiblingKeys, seed: Int) derives Eq

  /** It has few different seeds, so an equal memo is often at the same place of the next element. */
  private def genMemo(depth: Int, siblingKeys: SiblingKeys): Gen[Element[Int]] =
    for {
      seed <- Gen.int(Range.constant(0, 3))
    } yield memo(MemoPart(depth - 1, siblingKeys, seed))(elementOf)

  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  private def elementOf(part: MemoPart): Element[Int] = {
    val (_, element) =
      genElementWith(part.depth, part.siblingKeys).run(Size(20), Seed.fromLong(part.seed.toLong)).value
    element.getOrElse(text("no element"))
  }

  /** It has few different values, so the same image is often in 2 elements. */
  def genImageBytes: Gen[ImageBytes] =
    Gen.list(Gen.byte(Range.constant(0.toByte, 2.toByte)), Range.constant(0, 1)).map(bytes => ImageBytes(bytes.toArray))

  def genImageSource: Gen[ImageSource] =
    Gen.choice1(
      for {
        format <- Gen.element1(ImageFormat.Png, ImageFormat.Svg)
        bytes  <- genImageBytes
      } yield ImageSource.bytes(format, bytes),
      Gen.element1("https://example.com/a.png", "https://example.com/b.png").map(ImageSource.uri(_)),
    )

  def genImageStyle: Gen[ImageStyle] =
    for {
      objectFit <- genOf(ObjectFit.values)
      colors    <- genOf(ImageColors.values)
    } yield ImageStyle(objectFit, colors)

  def genImg: Gen[Element.Img[Int]] =
    for {
      styles   <- genStateStyles
      handlers <- genHandlers
      focus    <- genFocusOptions
      source   <- genImageSource
      style    <- genImageStyle
    } yield new Element.Img(styles, handlers, focus, source, style)

  def genSvg: Gen[Element.Svg[Int]] =
    for {
      styles   <- genStateStyles
      handlers <- genHandlers
      focus    <- genFocusOptions
      data     <- genImageBytes
    } yield new Element.Svg(styles, handlers, focus, data)

  /** It has few different texts, so a field often keeps its text. */
  def genTextField: Gen[Element.TextField[Int]] =
    for {
      styles      <- genStateStyles
      handlers    <- genHandlers
      textChanged <- genHandler[String](_.length, _.isEmpty).option
      focus       <- genFocusOptions
      text        <- Gen.element1("", "a", "한글 😀")
      placeholder <- Gen.element1("", "Name")
    } yield new Element.TextField(styles, handlers.copy(textChanged = textChanged), focus, text, placeholder)

  /** An `img` or an `svg`. */
  def genImage: Gen[Element[Int]] =
    Gen.choice1(genImg.map(img => img: Element[Int]), genSvg.map(svg => svg: Element[Int]))

  def genKey: Gen[Key] =
    for {
      n   <- Gen.long(Range.constant(0L, 6L))
      key <- Gen.element1(Key.Number(n), Key.from(s"key ${n.show}").getOrElse(Key.Number(n)))
    } yield key

  def genDiv(depth: Int): Gen[Element[Int]] = genDivWith(depth, SiblingKeys.Unique)

  /** A list whose rows can be each element, also a list. */
  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  private def genVirtualList(depth: Int, siblingKeys: SiblingKeys): Gen[Element[Int]] =
    for {
      styles   <- genStateStyles
      handlers <- genHandlers
      focus    <- genFocusOptions
      height   <- genAbsoluteLength
      rows     <- Gen.list(
                    for {
                      key     <- genKey
                      element <- genElementWith(depth - 1, siblingKeys)
                    } yield (key, element),
                    Range.linear(0, 5),
                  )
    } yield {
      val items = siblingKeys match {
        case SiblingKeys.Unique => rows.distinctBy { case (key, _) => key }
        case SiblingKeys.CanRepeat => rows
      }
      val list  = virtualList(items.toVector, height) { case (key, _) => key } { case (_, element) => element }
      new Element.VirtualList(styles, handlers, focus, list.rowHeight, list.rows)
    }

  @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
  private def genDivWith(depth: Int, siblingKeys: SiblingKeys): Gen[Element[Int]] =
    for {
      styles   <- genStateStyles
      handlers <- genHandlers
      focus    <- genFocusOptions
      layer    <- Gen.frequency1(3 -> Gen.constant(Layer.InLayout), 1 -> genLayer)
      elements <- Gen.list(genElementWith(depth - 1, siblingKeys), Range.linear(0, 5))
      keys     <- Gen.list(genKey.option, Range.singleton(elements.length))
    } yield {
      val (_, children) = elements.zip(keys).mapAccumulate(Set.empty[Key]) {
        case (used, (element, Some(key))) if siblingKeys === SiblingKeys.CanRepeat || !used.contains(key) =>
          (used + key, element.key(key))
        case (used, (element, _)) => (used, element)
      }
      Element.Div(styles.copy(presentation = styles.presentation.copy(layer = layer)), handlers, focus, children)
    }

}
