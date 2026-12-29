package gpui4s.app

import gpui4s.core.{div, text, Pixels, Style}
import hedgehog.*
import hedgehog.runner.*

/** Uses the style methods as an app does that does not import `gpui4s.core.*`.
  * The package is not inside `gpui4s.core`, because Scala finds the members of an outer package without an import.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object StyleImportSpec extends Properties {

  override def tests: List[Test] = List(
    example("the style methods of a div need no import", testDiv),
    example("the style methods of a style need no import", testStyle),
    example("px works as a unit and as a padding in one expression", testPx),
    example("a text has no style methods", testText),
  )

  def testDiv: Result =
    div.flex.gap(Pixels(8f))(text("a")).styles.base ==== div.withStyle(Style.empty.flex.gap(Pixels(8f))).styles.base

  def testStyle: Result =
    Style.empty.px(Pixels(8f)) ==== Style.empty.pl(Pixels(8f)).pr(Pixels(8f))

  def testPx: Result = {
    import gpui4s.core.px
    div.px(8.px).styles.base ==== div.px(Pixels(8f)).styles.base
  }

  def testText: Result =
    Result.all(
      List(
        Result.assert(!scala.compiletime.testing.typeChecks("""text("a").flex""")).log("text has flex"),
        Result.assert(scala.compiletime.testing.typeChecks("""div(text("a")).flex""")).log("div has no flex"),
      )
    )

}
