package gpui4s.web.test

import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import scala.concurrent.Future

/** An app with key bindings and a text field that writes each action to the page.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object ActionTestApp extends Gpui4sApp[Future, String, ActionTestApp.Msg] {

  enum Msg {
    case Typed(text: String)
    case Search
    case Called(name: String)
  }

  private val Search: Action = Action("search")
  private val Save: Action   = Action("save")
  private val Letter: Action = Action("letter")

  private val field: FocusHandle = FocusHandle(Key("field"))

  override def window: WindowOptions = WindowOptions.titled("Action test")

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  override def keyBindings(model: String): List[KeyBinding] =
    List(
      KeyBinding(Shortcut.secondary(KeyName("f")), Search),
      KeyBinding(Shortcut.secondary(KeyName("s")), Save),
      KeyBinding(Shortcut.key(KeyName("n")), Letter),
      KeyBinding(Shortcut.key(KeyName("ㅎ")), Letter),
      KeyBinding(Shortcut.key(KeyName("?")), Letter),
      KeyBinding(Shortcut.key(KeyName.Enter), Letter),
    )

  /** The model is the text of the field. */
  override def program: Program[Future, String, Msg] =
    Program(
      init = ("", Cmd.none),
      update = {
        case (Msg.Typed(text), _) =>
          TestPage.addEvent(s"text $text")
          (text, Cmd.none)
        case (Msg.Search, model) =>
          TestPage.addEvent("search")
          (model, Cmd.focus(field))
        case (Msg.Called(name), model) =>
          TestPage.addEvent(name)
          (model, Cmd.none)
      },
      view = view,
      subscriptions = _ => Sub.none,
    )

  private def view(model: String): Element[Msg] =
    div
      .size(Fraction(1f))
      .bg(Color.rgb(0xffffff))
      .p(20.px)
      .onAction(Search, Msg.Search)
      .onAction(Save, Msg.Called("save"))
      .onAction(Letter, Msg.Called("letter"))(
        text("Action test"),
        textField(model).trackFocus(field).w(300.px).onTextChanged(Msg.Typed(_)),
        button("inner").tabIndex(0).onAction(Save, Msg.Called("save inner")).onClick(Msg.Called("click")),
      )

}
