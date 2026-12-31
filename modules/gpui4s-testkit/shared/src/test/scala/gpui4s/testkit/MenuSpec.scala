package gpui4s.testkit

import cats.Id
import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import gpui4s.runtime.*
import gpui4s.ui.AppEntry
import hedgehog.*
import hedgehog.runner.*

import java.util.concurrent.atomic.AtomicReference
import scala.annotation.tailrec

/** The menus of the platform with the reference backend: when the backend gets them, and what an app gets when its
  * platform has none.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
object MenuSpec extends Properties {

  override def tests: List[Test] = List(
    example("an app has the standard menus, and the backend gets them one time", testStandard),
    example("the menus follow the model, and come only when they change", testModel),
    example("equal menus do not go to the backend again, also after an exception", testBatches),
    example("a function for the menus that throws is reported, and the earlier ones stay", testThrows),
    example("a submenu below the last level does not go to the backend", testLevels),
    example("marked changes only an item that calls an action", testMarked),
    example("a platform with no menu bar reports the menus of an app one time", testMissing),
    example("a platform with no menu bar reports nothing for the standard menus and for none", testMissingStandard),
    example("each missing feature has a message", testMessages),
  )

  private val Save: Action = Action("save")

  private def file(label: String): Menu = Menu("파일")(MenuItem(label, Save))

  final private class App(backend: ReferenceBackend, menusOf: Option[Int => List[Menu]], textOf: Int => String)
      extends AppEntry[Id, Int, Int] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)

    override def window: WindowOptions = WindowOptions.titled("menus")

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def menus(model: Int): List[Menu] = menusOf.fold(super.menus(model))(_(model))

    override def program: Program[Id, Int, Int] =
      Program(
        (0, Cmd.none),
        (msg, model) => (msg + model, Cmd.none),
        model => div.onAction(Save, 1)(text(textOf(model))),
        _ => Sub.none
      )

    def click(): Unit = backend.tree.actions.keys.foreach(node => backend.send(List(Event.ActionCalled(node, Save))))

    def texts: List[String] = backend.tree.nodes.values.collect { case ReferenceNode.Text(text) => text }.toList

    def menusOfBackend: List[Menu] = backend.tree.menus

    def batches: Int = backend.batches

    def start(): App = {
      val _ = runWith(backend)
      backend.send(List(Event.WindowOpened(WindowId(1L))))
      this
    }
  }

  private def start(menusOf: Int => List[Menu]): App = new App(ReferenceBackend.create(), menusOf.some, _.show).start()

  private def without(menusOf: Option[Int => List[Menu]]): App =
    new App(ReferenceBackend.without(Set(PlatformFeature.Menus)), menusOf, _.show).start()

  def testStandard: Result = {
    val app = new App(ReferenceBackend.create(), none, _.show).start()
    Result.all(
      List(
        app.menusOfBackend ==== Menu.standard,
        Menu.standard.map(_.title) ==== List("App", "Edit", "Window"),
        // Each command is in one of them.
        Menu
          .standard
          .flatMap(_.items)
          .collect { case MenuItem.Standard(_, command) => command }
          .sortBy(_.ordinal) ==== MenuCommand.values.toList,
      )
    )
  }

  def testModel: Result = {
    val app    = start(model => List(file(if (model < 2) "Save" else "저장")))
    app.click()
    val same   = app.menusOfBackend
    app.click()
    val second = app.menusOfBackend
    Result.all(
      List(
        same ==== List(file("Save")),
        second ==== List(file("저장")),
        app.errors.get ==== List.empty,
      )
    )
  }

  /** Only the menus can change here, so a batch means that the backend got them again. */
  def testBatches: Result = {
    val menusOf = (model: Int) => if (model === 1) sys.error("menus") else List(file(if (model < 4) "Save" else "저장"))
    val app     = new App(ReferenceBackend.create(), menusOf.some, _ => "text").start()
    val batches = List.fill(4)(()).map { _ =>
      app.click()
      app.batches
    }
    Result.all(List(batches ==== List(1, 1, 1, 2), app.menusOfBackend ==== List(file("저장"))))
  }

  def testThrows: Result = {
    val app    = start(model => if (model === 1) sys.error("menus") else List(file(model.show)))
    app.click()
    val failed = (app.menusOfBackend, app.texts)
    app.click()
    Result.all(
      List(
        failed ==== ((List(file("0")), List("1"))),
        app.menusOfBackend ==== List(file("2")),
        app.errors.get.collect { case RuntimeError.AppFailed(function, _) => function } ==== List(AppFunction.Menus),
      )
    )
  }

  /** `levels` menus inside each other, with an item in the last one. */
  private def nested(levels: Int): Menu =
    List.fill(levels)(()).foldLeft(file("last"))((menu, _) => Menu("menu", List(MenuItem.Submenu(menu))))

  def testLevels: Result = {
    @tailrec
    def depth(menu: Menu, count: Int): Int = menu.items match {
      case MenuItem.Submenu(inner) :: Nil => depth(inner, count + 1)
      case _ => count
    }
    val deepest                            = start(_ => List(nested(Menu.MaxLevels)))
    val tooDeep                            = start(_ => List(nested(Menu.MaxLevels + 3)))
    Result.all(
      List(
        deepest.menusOfBackend ==== List(nested(Menu.MaxLevels)),
        tooDeep.menusOfBackend.map(depth(_, 0)) ==== List(Menu.MaxLevels),
        tooDeep.errors.get ==== List.empty,
      )
    )
  }

  def testMarked: Result = Result.all(
    List(
      MenuItem("a", Save).marked(MenuMark.Checked) ==== MenuItem.Call("a", Save, MenuMark.Checked),
      MenuItem("a", Save).marked(MenuMark.Checked).marked(MenuMark.Unchecked) ==== MenuItem("a", Save),
      MenuItem.separator.marked(MenuMark.Checked) ==== MenuItem.Separator,
    )
  )

  def testMissing: Result = {
    val app = without(Some(model => List(file(model.show))))
    app.click()
    app.click()
    Result.all(
      List(
        app.menusOfBackend ==== List.empty,
        app.texts ==== List("2"),
        app.errors.get ==== List(RuntimeError.NotSupported(PlatformFeature.Menus)),
      )
    )
  }

  def testMissingStandard: Result = {
    val standard = without(none)
    val empty    = without(Some(_ => List.empty))
    // The first own menu is the first use.
    val later    = without(Some(model => if (model === 0) Menu.standard else List(file("a"))))
    val before   = later.errors.get
    later.click()
    Result.all(
      List(
        (standard.errors.get, standard.menusOfBackend) ==== ((List.empty, List.empty)),
        empty.errors.get ==== List.empty,
        before ==== List.empty,
        later.errors.get ==== List(RuntimeError.NotSupported(PlatformFeature.Menus)),
      )
    )
  }

  def testMessages: Result = {
    val messages = PlatformFeature.values.toList.map(RuntimeError.NotSupported(_).message)
    Result.all(
      List(messages.distinct.length ==== PlatformFeature.values.length, Result.assert(messages.forall(_.nonEmpty)))
    )
  }

}
