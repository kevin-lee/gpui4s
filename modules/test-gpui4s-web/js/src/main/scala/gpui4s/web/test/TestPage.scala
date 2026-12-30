package gpui4s.web.test

import scala.scalajs.js
import scala.scalajs.js.annotation.JSImport

/** What the browser test reads and calls: the global object `gpui4sTest`.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
object TestPage {

  private val errors: js.Array[String] = js.Array()

  private val log: js.Array[String] = js.Array()

  private val events: js.Array[String] = js.Array()

  def addEvent(line: String): Unit = {
    val _ = events.push(line)
  }

  def addError(error: String): Unit = {
    val _ = errors.push(error)
  }

  def addLog(line: String): Unit = {
    val _ = log.push(line)
  }

  /** @param finishSaves ends the work of each "Save" that runs now, as a success for `true`
    * @param countSaves  gives the number of them
    * @param countViews  gives the number of calls of `view` of [[MouseTestApp]]
    * @param countRows   gives the number of rows that [[ListTestApp]] made
    * @param ask         shows the question of [[MouseTestApp]] or of [[KeyTestApp]]
    */
  def install(
    finishSaves: Boolean => Unit,
    countSaves: () => Int,
    countViews: () => Int,
    countRows: () => Int,
    ask: () => Unit,
  ): Unit =
    js.Dynamic.global.globalThis.gpui4sTest = js
      .Dynamic
      .literal(
        errors = errors,
        log = log,
        finishSaves = finishSaves: js.Function1[Boolean, Unit],
        countSaves = countSaves: js.Function0[Int],
        events = events,
        countViews = countViews: js.Function0[Int],
        countRows = countRows: js.Function0[Int],
        ask = ask: js.Function0[Unit],
      )

  /** The part of the address of the page after the path, for example `?checks`. */
  def search: String = (js.Dynamic.global.location.search: Any) match {
    case search: String => search
    case _ => ""
  }

  /** The part of the address of the page before the path, for example `http://127.0.0.1:8080`. */
  def origin: String = (js.Dynamic.global.location.origin: Any) match {
    case origin: String => origin
    case _ => ""
  }

}

/** The functions that exist only in a shim with the feature `test-support`.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
@js.native
@JSImport("gpui4s-shim-web", JSImport.Namespace)
object ShimWebTest extends js.Object {

  /** Panics inside the shim. */
  def testPanic(): Int = js.native

  /** The next start gets a font that is not valid. */
  def testBreakFont(): Unit = js.native

}
