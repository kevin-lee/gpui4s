package gpui4s.headless

import cats.Id
import cats.syntax.all.*
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*
import hedgehog.*
import hedgehog.runner.*

import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/** The images, from Scala to GPUI and back. The test window has no graphics, so the size of an element shows that GPUI
  * decoded an image. The browser test looks at the pixels.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object ImageHeadlessSpec extends Properties {

  override def tests: List[Test] = List(
    example("img has the size of its image, and svg has the size of its style", testSizes),
    example("the memory of an image is free when no element shows it", testRelease),
    example("broken bytes and an address with no image each give 1 error, and the app continues", testFailures),
    example("img and svg get clicks and the focus", testClicks),
  )

  private val png: ImageSource = ImageSource.bytes(
    ImageFormat.Png,
    ImageBytes(
      Base64
        .getDecoder
        .decode(
          "iVBORw0KGgoAAAANSUhEUgAAACgAAAAUCAIAAABwJOjsAAAAKUlEQVR42mO4ysBANtJM+k82Yhi1eNTiUYtHLR61eNTiUYtHLR45FgMAwaK0nocedBkAAAAASUVORK5CYII="
        )
    ),
  )

  private val icon: ImageBytes = ImageBytes.ofText(
    """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="30"><rect width="10" height="30"/></svg>"""
  )

  /** The model has the messages, the last one first. */
  private class TestApp(viewOf: List[String] => List[Element[String]]) extends AppEntry[Id, List[String], String] {
    val errors: AtomicReference[List[RuntimeError]] = new AtomicReference(List.empty)

    override def window: WindowOptions = WindowOptions("images", 300.px, 200.px)

    override def onError(error: RuntimeError): Unit = {
      val _ = errors.updateAndGet(error :: _)
    }

    override def program: Program[Id, List[String], String] = Program(
      init = (List.empty, Cmd.none),
      update = (msg, model) => (msg :: model, Cmd.none),
      view = model =>
        div
          .flex
          .flexCol
          .itemsStart(
            button("next").onClick("next") :: text(model.reverse.mkString(" ")) :: viewOf(model)*
          ),
      subscriptions = _ => Sub.none,
    )
  }

  private def sizes(app: HeadlessApp): List[Option[(Float, Float)]] =
    app.imageNodes.map(app.boundsOf(_).map(bounds => (bounds.width, bounds.height)))

  def testSizes: Result = {
    val colored = ImageSource.bytes(ImageFormat.Svg, icon)
    val entry   = new TestApp(_ => List(img(png), img(png).h(60.px), img(colored), svg(icon).size(24.px)))
    HeadlessApp.run(entry) { app =>
      Result.all(
        List(
          app.started ==== Right(()),
          sizes(app) ==== List(Some((40f, 20f)), Some((120f, 60f)), Some((10f, 30f)), Some((24f, 24f))),
          app.drawnImages ==== Set(png, colored),
          app.images.size ==== 2,
          app.treesAgree ==== true,
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testRelease: Result = {
    val entry = new TestApp(model => {
      model.length match {
        case 0 => List(img(png), img(png))
        case 1 => List(img(png))
        case 2 => List.empty
        case _ => List(img(png))
      }
    })
    HeadlessApp.run(entry) { app =>
      val first    = app.images.keys.toList
      def inMemory = first.map(app.hasInMemory)
      val two      = inMemory
      val clicks   = List(app.click("next"))
      val one      = inMemory
      val clicked  = app.click("next")
      val none     = inMemory
      val images   = app.images.size
      val back     = app.click("next")
      Result.all(
        List(
          (clicked :: back :: clicks).sequence_ ==== Right(()),
          two ==== List(true),
          one ==== List(true),
          none ==== List(false),
          images ==== 0,
          // The image that comes back has a new ID.
          app.images.keys.toList.map(id => (first.contains(id), app.hasInMemory(id))) ==== List((false, true)),
          sizes(app) ==== List(Some((40f, 20f))),
          app.treesAgree ==== true,
          entry.errors.get ==== List.empty,
        )
      )
    }
  }

  def testFailures: Result = {
    val broken = ImageSource.bytes(ImageFormat.Png, ImageBytes(Array[Byte](1, 2, 3)))
    // The client of the test window answers each address with the status 404.
    val absent = ImageSource.uri("https://example.com/absent.png")
    val shape  = ImageBytes.ofText("not an SVG")
    val entry  = new TestApp(_ => List(img(broken), img(broken), img(absent), svg(shape).size(20.px), img(png)))
    HeadlessApp.run(entry) { app =>
      val clicks  = List(app.click("next"), app.click("next"))
      val sources = entry.errors.get.collect { case RuntimeError.ImageFailed(source, _) => source }
      Result.all(
        List(
          app.started ==== Right(()),
          clicks.sequence_ ==== Right(()),
          entry.errors.get.length ==== 3,
          sources.toSet ==== Set(broken, absent, ImageSource.bytes(ImageFormat.Svg, shape)),
          Result.assert(entry.errors.get.exists(_.message.contains("404"))).log(entry.errors.get.toString),
          sizes(app) ==== List(Some((0f, 0f)), Some((0f, 0f)), Some((0f, 0f)), Some((20f, 20f)), Some((40f, 20f))),
          app.drawnTexts ==== List("next", "next next"),
          app.drawnImages ==== Set(png),
        )
      )
    }
  }

  def testClicks: Result = {
    val entry = new TestApp(_ =>
      List(
        img(png).onClick("img").tabIndex(0).onFocus("focus-img"),
        svg(icon).size(20.px).onClick("svg").tabIndex(0).onFocus("focus-svg"),
      )
    )
    HeadlessApp.run(entry) { app =>
      val clicks = app.imageNodes.traverse_(app.clickNode(_))
      val key    = app.key("shift-tab")
      val enter  = app.key("enter")
      Result.all(
        List(
          List(clicks, key, enter).sequence_ ==== Right(()),
          app.focused ==== app.imageNodes.headOption,
          app.drawnTexts.lastOption.map(_.split(" ").toList.sorted) ====
            Some(List("focus-img", "focus-img", "focus-svg", "img", "img", "svg")),
        )
      )
    }
  }

}
