package todo

import gpui4s.ui.*

import java.util.Base64

/** The images of the to-do list. Their bytes are in the source, because shared code has no common way to read a file on
  * the desktop and in a browser.
  *
  * Each one is a `val`, so each `view` uses the same value, and the bytes go to GPUI only one time.
  *
  * @author Kevin Lee
  * @since 2026-12-30
  */
object Pictures {

  /** A white check mark on green, 64 x 64 pixels, as Portable Network Graphics (PNG). */
  val logo: ImageSource = ImageSource.bytes(
    ImageFormat.Png,
    ImageBytes(
      Base64
        .getDecoder
        .decode(
          "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAYAAACqaXHeAAADHElEQVR42u2Xy2vUQBzH83940UsveogiUsFHpKJSxAYU9GAlN1Go" +
            "UEHRFhRqBWGrObTgQQQRH1BE6tKDeMm5hRq8WFsPOdhdRdCxW1Bv4/xCUmPcdB55TTId+ELIhpnf5zMvVut7dFRjiEFikzgkiARL" +
            "GhTUaAc1U9loH1gknsTAtHgBA7cAncStMHg8bsDEJMCUfJmn2R4mTYBZQ/B4zCQBek1nvttK0LsJcBWAj54J/wiwFIIP498O2v77" +
            "hyAeCVYswOwLMBSED2OAAFthATYIcBQW4IAApLAApCkM72dTgPICeu/uw1XN4GPLT5o+King6qvruL36GYcNnuGdEgLGXt/GSU1E" +
            "QqUEXJgewhs1WAm1FQB7fe33GqY13jOhEgIOTx1jgq+lAIBf/rrMBF/LLbDw6S1mbUKH4K7xPVjWNN/NMsM/nXsuNIa0Aibe3GOG" +
            "B1Gi40gp4GZzjBl+6ctSqrGkE3DmwVku+IONvnIFQMGQrOA7vzpM8PDd8cmB1GMKC7g8fQW3frTXC4JneCfaH8xktD8afFbSNVH4" +
            "pAb7VwQeljNrExkjUwG0meItkOe6yxLeF7BjZCfmyanJ00yFjr64wdTfzEKTGR6+5a2XltwEsEiA38uEFxIAaX1vpZbAA7/Y/oD3" +
            "3jogj4BLT4YxT4tLgFXEet2B7LzghQXwzmBUwpFGP9ddD7Lygk8lQETCndmGv5xZW97wqQWISMjqAJVGQB4SYKUUAe8L6BnejrPI" +
            "tWejmcC/nJ/BWdXEEi3LztJKmPs4Xyh85gLSSHi/soh3j/RWX4CIhNWfnVLgcxPAIwHgByZOlgKfqwBWCYNTVmnwuQugSYDfyoQv" +
            "RADk4sMhvPLt7x8oeIZ3ZcP7Arad78FFpX/8hJ8ix6RFk6mYTQElCUAKC0AgwFFYgAMCbIUF2CDAUFiAAQIgnoLwwKxpW85thVgk" +
            "WLEA87oAiKsQvBtyRwXoJEgBeBSw/icAYiogwIwyxwWEElBNZ96M83YTEG4Ht2Z7Xu/GmiQgejt4FQb3wtM+KTQBYQwSm8SRfHug" +
            "oEY7qJnK9geJcv+afDiTcwAAAABJRU5ErkJggg=="
        )
    ),
  )

  /** The icons have no color of their own. `svg` paints them in the text color. */
  val check: ImageBytes = icon("M3 8.5 L6.5 12 L13 4.5")

  val circle: ImageBytes = icon("M8 3 A5 5 0 1 1 7.99 3 Z")

  val up: ImageBytes = icon("M8 13 V3.5 M3.5 8 L8 3.5 L12.5 8")

  val cross: ImageBytes = icon("M4 4 L12 12 M12 4 L4 12")

  private def icon(path: String): ImageBytes = ImageBytes.ofText(
    s"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" fill="none" stroke="#000" stroke-width="2"
       |  stroke-linecap="round" stroke-linejoin="round"><path d="$path"/></svg>""".stripMargin
  )

}
