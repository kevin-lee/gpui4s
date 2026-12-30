package gpui4s.headless

import cats.derived.*
import cats.{Eq, Id}
import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** Popups, menus and tooltips, from a person in GPUI to `update`.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object PopupHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("a menu opens below its button, takes the focus, and gives it back after a selection", testMenu),
    example("a press outside and Escape close the menu, and a click on its button toggles it", testClose),
    example("a person types into a field while a popup is open, with marked Korean text too", testType),
    example("a tooltip shows after a time with no message", testTooltip),
  )

  private enum Open derives Eq {
    case Nothing
    case Menu
    case Popup
  }

  final private case class Model(text: String, open: Open, log: List[String])

  private enum Msg {
    case Typed(text: String)
    case Toggle(open: Open)
    case Close
    case Pick(item: String)
  }

  final private class PopupApp extends AppEntry[Id, Model, Msg] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)
    val last: AtomicReference[Model]                = new AtomicReference(Model("", Open.Nothing, List.empty))
    val updates: AtomicReference[Int]               = new AtomicReference(0)

    override def window: WindowOptions = WindowOptions("popups", 300.px, 200.px)

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def program: Program[Id, Model, Msg] = Program(
      init = (last.get, Cmd.none),
      update = (msg, model) => {
        val next = msg match {
          case Msg.Typed(text) => model.copy(text = text)
          case Msg.Toggle(open) => model.copy(open = if (model.open === open) Open.Nothing else open)
          case Msg.Close => model.copy(open = Open.Nothing)
          case Msg.Pick(item) => model.copy(open = Open.Nothing, log = item :: model.log)
        }
        last.set(next)
        updates.updateAndGet(_ + 1)
        (next, Cmd.none)
      },
      view = model => {
        val more  = button("More").w(100.px).h(20.px).tabIndex(0).onClick(Msg.Toggle(Open.Menu))(tooltip(text("tip")))
        val field = textField(model.text).placeholder("Name").w(100.px).h(20.px).onTextChanged(Msg.Typed(_))
        val items = List("Rename", "Remove").map(name => menuItem(name).h(20.px).onClick(Msg.Pick(name)))
        div
          .flex
          .flexCol(
            model.open match {
              case Open.Menu => more(menu(Placement.below).onDismiss(Msg.Close)(items*))
              case Open.Nothing | Open.Popup => more
            },
            model.open match {
              case Open.Popup => div(field, popup(Placement.right).onDismiss(Msg.Close)(text("hint")))
              case Open.Nothing | Open.Menu => div(field)
            },
            button("Hint").w(100.px).h(20.px).onClick(Msg.Toggle(Open.Popup)),
          )
      },
      subscriptions = _ => Sub.none,
    )
  }

  private def isOpen(entry: PopupApp): Boolean = entry.last.get.open =!= Open.Nothing

  def testMenu: Result = {
    val entry = new PopupApp
    HeadlessApp.run(entry) { app =>
      val opened = List("tab", "enter").traverse_(app.key(_))
      val shown  = (isOpen(entry), app.focusedLabel, app.bounds("Rename").map(bounds => (bounds.x, bounds.y)))
      val moved  = app.key("down")
      val second = app.focusedLabel
      val picked = app.key("enter")
      val texts  = app.drawnTexts
      Result.all(
        List(
          (opened, moved, picked) ==== ((().asRight, ().asRight, ().asRight)),
          shown ==== ((true, "Rename".some, (0f, 24f).some)),
          second ==== "Remove".some,
          entry.last.get.log ==== List("Remove"),
          Result.assert(!isOpen(entry)),
          Result.assert(!texts.contains("Rename")),
          app.focusedLabel ==== "More".some,
          Result.assert(app.treesAgree),
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testClose: Result = {
    val entry = new PopupApp
    HeadlessApp.run(entry) { app =>
      def after(act: => Any): Boolean = {
        val _ = act
        isOpen(entry)
      }
      val seen                        = List(
        after(app.click("More")),
        after(app.key("escape")),
        after(app.click("More")),
        // The popup does not close by the press, so the click closes it, and does not open it again.
        after(app.click("More")),
        after(app.click("More")),
        after(app.pressAt(250f, 150f)),
      )
      Result.all(
        List(
          seen ==== List(true, false, true, false, true, false),
          app.releaseAt(250f, 150f) ==== ().asRight,
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testType: Result = {
    val entry = new PopupApp
    HeadlessApp.run(entry) { app =>
      val typed    = List(app.click("Hint"), app.key("tab"), app.key("tab"), app.typeText("ab")).sequence_
      val first    = (entry.last.get.text, isOpen(entry))
      val composed = app.compose("하")
      // The IME gets the key, so the popup stays open.
      val _        = app.key("escape")
      val marked   = (entry.last.get.text, isOpen(entry))
      val finished = List(app.commit("하"), app.key("escape")).sequence_
      Result.all(
        List(
          (typed, composed, finished) ==== ((().asRight, ().asRight, ().asRight)),
          first ==== (("ab", true)),
          marked ==== (("ab하", true)),
          (entry.last.get.text, isOpen(entry)) ==== (("ab하", false)),
          app.typeText("c") ==== ().asRight,
          entry.last.get.text ==== "ab하c",
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testTooltip: Result = {
    val entry = new PopupApp
    HeadlessApp.run(entry) { app =>
      val before = List(app.moveOver("More"), app.advance(300)).sequence_
      val early  = app.drawnTexts.contains("tip")
      val later  = app.advance(300)
      val shown  = app.drawnTexts.contains("tip")
      val left   = List(app.moveTo(250f, 150f), app.advance(1)).sequence_
      Result.all(
        List(
          (before, later, left) ==== ((().asRight, ().asRight, ().asRight)),
          (early, shown, app.drawnTexts.contains("tip")) ==== ((false, true, false)),
          entry.updates.get ==== 0,
        )
      )
    }
  }

}
