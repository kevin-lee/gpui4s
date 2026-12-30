package gpui4s.core

import cats.derived.*
import cats.syntax.all.*
import cats.{Eq, Show}

/** The size of a [[canvas]] inside its border, in pixels.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
final case class CanvasSize(width: Float, height: Float) derives Eq, Show

/** Which part of a text is at its place. */
enum TextAlign derives Eq, Show {
  case Start
  case Center
  case End
}

/** Which one of the 2 arcs between 2 points a path uses. */
enum ArcSize derives Eq, Show {

  /** Not more than half of the circle. */
  case Small

  /** Not less than half of the circle. */
  case Large
}

/** The direction in which a path goes along an arc. */
enum ArcDirection derives Eq, Show {
  case Clockwise
  case Counterclockwise
}

/** A part of a [[Path]]. It starts at the end of the one before it. */
enum PathStep derives Eq, Show {

  /** Starts a new part of the path, with no line to it. */
  case MoveTo(end: Position)
  case LineTo(end: Position)
  case CurveTo(end: Position, control: Position)
  case CubicTo(end: Position, firstControl: Position, secondControl: Position)
  case ArcTo(end: Position, radius: Pixels, size: ArcSize, direction: ArcDirection)

  /** A line to the start of this part of the path. */
  case Close
}

/** Lines, curves and arcs for a [[canvas]]. Build it with the methods, for example a triangle:
  * {{{
  * Path.from(0f, 0f).lineTo(20f, 0f).lineTo(10f, 15f).close
  * }}}
  */
final case class Path(steps: Vector[PathStep]) derives Eq, Show
object Path {

  /** An empty path that starts at a place. */
  def from(x: Float, y: Float): Path = Path(Vector(PathStep.MoveTo(Paint.position(x, y))))

  def line(fromX: Float, fromY: Float, toX: Float, toY: Float): Path = Path.from(fromX, fromY).lineTo(toX, toY)

  def circle(centerX: Float, centerY: Float, radius: Float): Path =
    Path
      .from(centerX - radius, centerY)
      .arcTo(centerX + radius, centerY, radius, ArcSize.Small, ArcDirection.Clockwise)
      .arcTo(centerX - radius, centerY, radius, ArcSize.Small, ArcDirection.Clockwise)
      .close

  extension (path: Path) {

    /** Starts a new part at a place, with no line to it. */
    def moveTo(x: Float, y: Float): Path = path.add(PathStep.MoveTo(Paint.position(x, y)))

    def lineTo(x: Float, y: Float): Path = path.add(PathStep.LineTo(Paint.position(x, y)))

    /** A quadratic Bézier curve. */
    def curveTo(x: Float, y: Float, controlX: Float, controlY: Float): Path =
      path.add(PathStep.CurveTo(Paint.position(x, y), Paint.position(controlX, controlY)))

    /** A cubic Bézier curve. */
    def cubicTo(
      x: Float,
      y: Float,
      firstControlX: Float,
      firstControlY: Float,
      secondControlX: Float,
      secondControlY: Float,
    ): Path = path.add(
      PathStep.CubicTo(
        Paint.position(x, y),
        Paint.position(firstControlX, firstControlY),
        Paint.position(secondControlX, secondControlY),
      )
    )

    /** A part of a circle. When the circle is too small to reach the place, it grows until it fits. */
    def arcTo(x: Float, y: Float, radius: Float, size: ArcSize, direction: ArcDirection): Path =
      path.add(PathStep.ArcTo(Paint.position(x, y), Paint.length(radius), size, direction))

    /** A line back to the start of this part. A filled path needs no `close`. */
    def close: Path = path.add(PathStep.Close)

    private def add(step: PathStep): Path = Path(path.steps :+ step)
  }
}

/** The line around a rectangle. It is inside the rectangle. */
final case class PaintBorder(width: Pixels, color: Color) derives Eq, Show

/** One thing that a [[canvas]] shows. The place 0, 0 is the top left corner, and `y` grows downwards.
  *
  * All numbers are pixels. A number that is not finite counts as 0, for example after a division by 0. So does a negative
  * length.
  */
enum Paint derives Eq, Show {
  case Rectangle(
    origin: Position,
    width: Pixels,
    height: Pixels,
    radius: Pixels,
    background: Option[Color],
    outline: Option[PaintBorder],
  )
  case Fill(path: Path, color: Color)
  case Stroke(path: Path, width: Pixels, color: Color)

  /** One line of text. With `None`, it has the size and the color of the text of the element.
    *
    * @param position the top of the line
    */
  case Text(
    content: String,
    position: Position,
    align: TextAlign,
    size: Option[AbsoluteLength],
    color: Option[Color],
  )
}
object Paint {

  /** A rectangle. It shows only with [[bg]] or [[border]]. */
  def rect(x: Float, y: Float, width: Float, height: Float): Paint.Rectangle =
    new Paint.Rectangle(position(x, y), length(width), length(height), Pixels(0f), none, none)

  /** The area inside a path. */
  def fill(path: Path, color: Color): Paint = Paint.Fill(path, color)

  /** The line along a path. The middle of the line is on the path. */
  def stroke(path: Path, width: Float, color: Color): Paint = Paint.Stroke(path, length(width), color)

  /** One line of text that starts at `x` and whose top is at `y`. A line break in it shows as a space. */
  def text(content: String, x: Float, y: Float): Paint.Text =
    new Paint.Text(content, position(x, y), TextAlign.Start, none, none)

  extension (rectangle: Paint.Rectangle) {
    def bg(color: Color): Paint.Rectangle = rectangle.copy(background = color.some)

    /** The radius of the 4 corners. */
    def rounded(radius: Float): Paint.Rectangle = rectangle.copy(radius = length(radius))

    def border(width: Float, color: Color): Paint.Rectangle =
      rectangle.copy(outline = PaintBorder(length(width), color).some)
  }

  extension (text: Paint.Text) {

    /** The center of the text is at `x`. */
    def center: Paint.Text = text.copy(align = TextAlign.Center)

    /** The text ends at `x`. */
    def end: Paint.Text = text.copy(align = TextAlign.End)

    def textSize[A: ToAbsoluteLength](size: A): Paint.Text = text.copy(size = size.toAbsoluteLength.some)

    def textColor(color: Color): Paint.Text = text.copy(color = color.some)
  }

  private[core] def position(x: Float, y: Float): Position = Position(finite(x), finite(y))

  private[core] def length(value: Float): Pixels = finite(Math.max(value, 0f))

  private def finite(value: Float): Pixels = Pixels.from(value).getOrElse(Pixels(0f))

}
