package gpui4s.web.test

import cats.Id
import gpui4s.runtime.RuntimeError
import gpui4s.ui.*

import java.util.Base64

/** An app with images. Each one has colors that no other element has, so the browser test finds them in the pixels.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object ImageTestApp extends Gpui4sApp[Id, Int, Unit] {

  /** 40 x 20 pixels. 10 pixels at the left are red (0xd50000), and the rest is blue (0x2962ff). */
  private val redAndBlue: ImageSource = ImageSource.bytes(
    ImageFormat.Png,
    ImageBytes(
      Base64
        .getDecoder
        .decode(
          "iVBORw0KGgoAAAANSUhEUgAAACgAAAAUCAIAAABwJOjsAAAAKUlEQVR42mO4ysCAB2km/acRYhi1eNTiUYtHLR61eNTiUYtHLR45FgMAQk5CFcrvgBgAAAAASUVORK5CYII="
        )
    ),
  )

  private val orange: ImageSource = ImageSource.bytes(
    ImageFormat.Svg,
    ImageBytes.ofText(
      """<svg xmlns="http://www.w3.org/2000/svg" width="30" height="20"><rect width="30" height="20" fill="#ff6d00"/></svg>"""
    ),
  )

  /** The file has the color red, and `svg` must not show it. */
  private val square: ImageBytes = ImageBytes.ofText(
    """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"><rect width="10" height="10" fill="#d50000"/></svg>"""
  )

  private val broken: ImageSource = ImageSource.bytes(ImageFormat.Jpeg, ImageBytes(Array[Byte](1, 2, 3)))

  /** The test puts `picture.png` next to the page. */
  private def address(name: String): ImageSource =
    ImageSource.uri(s"${TestPage.origin}/$name")

  override def window: WindowOptions = WindowOptions.titled("Image test")

  override def onError(error: RuntimeError): Unit = TestPage.addError(error.message)

  /** The model is the number of clicks. */
  override def program: Program[Id, Int, Unit] = Program(
    init = (0, Cmd.none),
    update = (_, model) => (model + 1, Cmd.none),
    view = view,
    subscriptions = _ => Sub.none,
  )

  private def view(model: Int): Element[Unit] =
    div
      .flex
      .flexCol
      .itemsStart
      .gap(10.px)
      .p(20.px)
      .size(Fraction(1f))
      .bg(Color.rgb(0xf5f5f5))(
        text("Image test"),
        text(s"Clicks: ${model.toString}"),
        div
          .flex
          .itemsStart
          .gap(10.px)(
            img(redAndBlue),
            img(redAndBlue).size(40.px).objectFit(ObjectFit.Fill),
            img(redAndBlue).size(40.px),
            img(redAndBlue).size(40.px).objectFit(ObjectFit.Cover),
            img(redAndBlue).size(20.px).objectFit(ObjectFit.None),
            img(redAndBlue).size(60.px).objectFit(ObjectFit.ScaleDown),
            img(redAndBlue).grayscale,
          ),
        img(orange),
        svg(square)
          .size(30.px)
          .textColor(Color.rgb(0x00c853))
          .hover(Style.empty.textColor(Color.rgb(0xaa00ff)))
          .onClick(()),
        div.textColor(Color.rgb(0xc51162))(svg(square).size(26.px)),
        img(address("picture.png")),
        img(address("absent.png")),
        img(broken),
      )

}
