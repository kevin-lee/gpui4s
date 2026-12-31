package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference

/** Text fields and the clipboard with the reference backend.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object TextFieldSpec extends Properties {

  override def tests: List[Test] = List(
    example("a new field gets its text, its placeholder and a place in the tab order", testCreate),
    example("a text that update accepts is not sent back", testEcho),
    example("a text that update changes is sent back as a correction", testCorrection),
    example("a field that the app clears gets a new text, and not a correction", testClear),
    example("a field with no handler shows the text of the model again, with no error", testNoHandler),
    example("a handler with no message has the same effect", testNoMessage),
    example("a field in a memo with an equal dependency shows the text of the model again", testMemo),
    example("many changes in one batch reach update in order, and get one answer", testBatch),
    example("the text stays in the window when view fails, and the next view decides", testViewFails),
    example("the messages of a mapped field have the type of the app", testMapped),
    example("a field that moves keeps its node, and a removed field is forgotten", testMoveAndRemove),
    example("a change of an unknown field is reported", testUnknown),
    property("the window shows the text of the model after each random act", testRandom),
    example("Cmd.readClipboard gets the text, no text and each error", testReadClipboard),
    example("Cmd.writeClipboard writes the text", testWriteClipboard),
    example("an answer with an unknown request is reported", testUnknownRequest),
    example("an exception in the function of Cmd.readClipboard is reported", testReadClipboardFails),
  )

  final private case class App(backend: ReferenceBackend, errors: AtomicReference[List[RuntimeError]]) {

    /** The first text field. */
    def field: NodeId = backend
      .tree
      .nodes
      .collect { case (id, ReferenceNode.TextField(_, _, _, _, _)) => id }
      .toList
      .minByOption(_.value)
      .getOrElse(NodeId(0L))

    /** What Scala sent for the field last. */
    def sent: Option[FieldText] = backend.tree.nodes.get(field).collect {
      case ReferenceNode.TextField(_, _, _, text, _) => text
    }

    def shown: Option[String] = backend.fieldText(field)
  }

  private def open[Model, Msg](first: Model)(
    update: (Msg, Model) => (Model, Cmd[Id, Msg])
  )(view: Model => Element[Msg]): App = {
    val backend = ReferenceBackend.create()
    val errors  = new AtomicReference(List.empty[RuntimeError])
    val _       = Runtime.start(
      Program[Id, Model, Msg]((first, Cmd.none), update, view, _ => Sub.none),
      WindowOptions("test", 300.px, 200.px),
      CloseQuestion.default,
      _ => List.empty,
      _ => List.empty,
      _ => List.empty,
      backend,
    ) { error =>
      val _ = errors.updateAndGet(error :: _)
    }
    backend.send(List(Event.WindowOpened(WindowId(1L))))
    App(backend, errors)
  }

  /** The model is the text, and the message is the new text. */
  private def openText(first: String)(change: String => String)(view: String => Element[String]): App =
    open[String, String](first)((text, _) => (change(text), Cmd.none))(view)

  private def simpleField(text: String): Element[String] = textField(text).onTextChanged(identity)

  private def correct(revision: Long, text: String): Option[FieldText] =
    FieldText(TextRevision(revision), TextUpdate.Correct, text).some

  private def replace(revision: Long, text: String): Option[FieldText] =
    FieldText(TextRevision(revision), TextUpdate.Replace, text).some

  def testCreate: Result = {
    val app = openText("a")(identity)(text => textField(text).placeholder("Name"))
    app.backend.tree.nodes.get(app.field) ==== Some(
      ReferenceNode.TextField(
        Map.empty,
        Set.empty,
        Focusability.TabStop(0),
        FieldText(TextRevision(0L), TextUpdate.Replace, "a"),
        "Name",
      )
    )
  }

  def testEcho: Result = {
    val app     = openText("")(identity)(simpleField)
    val batches = app.backend.batches
    app.backend.typeText(app.field, "ㅎ")
    app.backend.typeText(app.field, "하")
    Result.all(
      List(
        app.shown ==== Some("하"),
        app.backend.batches ==== batches,
        app.sent ==== Some(FieldText.empty),
        app.errors.get ==== List.empty,
      )
    )
  }

  def testCorrection: Result = {
    val app = openText("")(_.map(_.toUpper))(simpleField)
    app.backend.typeText(app.field, "a")
    app.backend.typeText(app.field, "Ab")
    Result.all(List(app.sent ==== correct(2L, "AB"), app.shown ==== Some("AB")))
  }

  def testClear: Result = {
    val app     = open[String, Option[String]]("")((typed, _) => (typed.getOrElse(""), Cmd.none)) { text =>
      div(
        textField(text).onTextChanged(_.some),
        button("clear").onClick(none),
      )
    }
    app.backend.typeText(app.field, "a")
    val buttons = app
      .backend
      .tree
      .nodes
      .collect { case (id, ReferenceNode.Div(_, listeners, _, _)) if listeners.contains(EventKind.Click) => id }
    app
      .backend
      .send(
        buttons.toList.map(Event.Click(_, ClickSource.Mouse, Position(0.px, 0.px), Set.empty, ClickCount(1)))
      )
    Result.all(List(app.sent ==== replace(1L, ""), app.shown ==== Some("")))
  }

  def testNoHandler: Result = {
    val app = openText("fixed")(identity)(textField)
    app.backend.typeText(app.field, "fixed!")
    Result.all(List(app.sent ==== correct(1L, "fixed"), app.shown ==== Some("fixed"), app.errors.get ==== List.empty))
  }

  def testNoMessage: Result = {
    val app     = openText("1")(identity) { text =>
      textField(text).onTextChangedWith(typed => Option.when(typed.forall(_.isDigit))(typed))
    }
    app.backend.typeText(app.field, "1a")
    val refused = app.shown
    app.backend.typeText(app.field, "12")
    Result.all(List(refused ==== Some("1"), app.shown ==== Some("12"), app.errors.get ==== List.empty))
  }

  def testMemo: Result = {
    val app   = openText("a")(_ => "a")(text => div(memo(text)(simpleField)))
    app.backend.typeText(app.field, "ab")
    val first = (app.sent, app.shown)
    app.backend.typeText(app.field, "ac")
    Result.all(List(first ==== ((correct(1L, "a"), Some("a"))), app.shown ==== Some("a")))
  }

  def testBatch: Result = {
    val seen    = new AtomicReference(List.empty[String])
    val app     = openText("") { text =>
      val _ = seen.updateAndGet(text :: _)
      text.map(_.toUpper)
    }(simpleField)
    val batches = app.backend.batches
    val field   = app.field
    app
      .backend
      .send(List("a", "ab", "abc").zipWithIndex.map {
        case (text, index) => Event.TextChanged(field, TextRevision(index.toLong + 1L), text)
      })
    Result.all(
      List(
        seen.get.reverse ==== List("a", "ab", "abc"),
        app.sent ==== correct(3L, "ABC"),
        app.backend.batches ==== batches + 1,
      )
    )
  }

  def testViewFails: Result = {
    val app    = openText("")(_.map(_.toUpper)) { text =>
      if (text === "BAD") sys.error("view") else simpleField(text)
    }
    app.backend.typeText(app.field, "bad")
    val failed = (app.shown, app.errors.get.length)
    app.backend.typeText(app.field, "bade")
    Result.all(List(failed ==== ((Some("bad"), 1)), app.sent ==== correct(2L, "BADE")))
  }

  def testMapped: Result = {
    val app   = open[Int, Int](0)((n, _) => (n, Cmd.none)) { n =>
      div(memo("x")(text => textField(text).onTextChanged(_.length)).map(_ * 10), text(n.show))
    }
    app.backend.typeText(app.field, "xyz")
    val texts = app.backend.tree.nodes.values.collect { case ReferenceNode.Text(text) => text }.toList
    texts ==== List("30")
  }

  def testMoveAndRemove: Result = {
    val app    = openText("")(identity) { model =>
      val field = simpleField(model).key(Key("field"))
      val other = text("other").key(Key("other"))
      model match {
        case "move" => div(other, field)
        case "remove" => div(other)
        case _ => div(field, other)
      }
    }
    val before = app.field
    app.backend.typeText(before, "move")
    val moved  = (app.field, app.shown)
    app.backend.typeText(before, "remove")
    val fields = app.backend.tree.nodes.collect { case (id, ReferenceNode.TextField(_, _, _, _, _)) => id }
    app.backend.send(List(Event.TextChanged(before, TextRevision(3L), "late")))
    Result.all(
      List(
        moved ==== ((before, Some("move"))),
        fields.toList ==== List.empty,
        app.errors.get ==== List(RuntimeError.HandlerNotFound(before)),
      )
    )
  }

  def testUnknown: Result = {
    val app = openText("")(identity)(simpleField)
    app.backend.send(List(Event.TextChanged(NodeId(99L), TextRevision(1L), "a")))
    app.errors.get ==== List(RuntimeError.HandlerNotFound(NodeId(99L)))
  }

  /** What `update` does with a typed text. */
  private enum Rule {
    case Accept
    case UpperCase
    case AtMostTwo
    case Refuse
  }

  private def applied(rule: Rule, before: String, typed: String): String = rule match {
    case Rule.Accept => typed
    case Rule.UpperCase => typed.map(_.toUpper)
    case Rule.AtMostTwo => typed.take(2)
    case Rule.Refuse => before
  }

  /** Each text belongs to one rule, so the rules mix in one app. The field is in a memo or not. */
  def testRandom: Property =
    for {
      rules  <- Gen
                  .list(
                    for {
                      rule <- Gen.element1(Rule.Accept, Rule.UpperCase, Rule.AtMostTwo, Rule.Refuse)
                      text <- Gen.string(Gen.element1('a', 'b', '한'), Range.linear(0, 4))
                    } yield (rule, text),
                    Range.linear(0, 20),
                  )
                  .log("acts")
      isMemo <- Gen.boolean.log("isMemo")
    } yield {
      val rule    = new AtomicReference(Rule.Accept)
      val app     = open[String, String]("")((typed, text) => (applied(rule.get, text, typed), Cmd.none)) { text =>
        div(if (isMemo) memo(text)(simpleField) else simpleField(text))
      }
      val results = rules.scanLeft("") {
        case (before, (next, typed)) => applied(next, before, typed)
      }
      val shown   = rules.map {
        case (next, typed) =>
          rule.set(next)
          app.backend.typeText(app.field, typed)
          app.shown
      }
      Result.all(List(shown ==== results.drop(1).map(_.some), app.errors.get ==== List.empty))
    }

  private def openClipboard(
    toMsg: Either[ClipboardError, Option[String]] => String
  ): App = open[List[String], String](List.empty) { (msg, model) =>
    msg match {
      case "read" => (model, Cmd.readClipboard(toMsg))
      case "write" => (model, Cmd.writeClipboard("copied"))
      case other => (model ::: List(other), Cmd.none)
    }
  }(model => div(textField("").onTextChanged(identity), text(model.mkString("; "))))

  private def log(app: App): List[String] =
    app.backend.tree.nodes.values.collect { case ReferenceNode.Text(text) => text }.toList

  def testReadClipboard: Result = {
    val app     = openClipboard {
      case Right(text) => text.fold("none")(text => s"text $text")
      case Left(ClipboardError.Unavailable) => "unavailable"
      case Left(ClipboardError.Denied(reason)) => s"denied $reason"
    }
    val answers = List(
      Right(Some("a")),
      Right(None),
      Left(ClipboardError.Unavailable),
      Left(ClipboardError.Denied("no")),
    )
    answers.foreach { answer =>
      app.backend.typeText(app.field, "read")
      app.backend.answerClipboard(answer)
    }
    Result.all(List(log(app) ==== List("text a; none; unavailable; denied no"), app.errors.get ==== List.empty))
  }

  def testWriteClipboard: Result = {
    val app    = openClipboard(_ => "")
    val before = app.backend.clipboard
    app.backend.typeText(app.field, "write")
    (before, app.backend.clipboard) ==== ((None, Some("copied")))
  }

  def testUnknownRequest: Result = {
    val app    = openClipboard(_ => "answer")
    app.backend.typeText(app.field, "read")
    app.backend.answerClipboard(Right(None))
    val answer = Event.ClipboardRead(RequestId(1L), Right(None))
    app.backend.send(List(answer))
    Result.all(
      List(log(app) ==== List("answer"), app.errors.get ==== List(RuntimeError.UnknownRequest(RequestId(1L))))
    )
  }

  def testReadClipboardFails: Result = {
    val app = openClipboard(_ => sys.error("toMsg"))
    app.backend.typeText(app.field, "read")
    app.backend.answerClipboard(Right(None))
    app.errors.get.collect { case RuntimeError.AppFailed(function, _) => function } ====
      List(AppFunction.ReadClipboardToMsg)
  }

}
