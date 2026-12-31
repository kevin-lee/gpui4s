package gpui4s.core

import refined4s.*
import refined4s.modules.cats.derivation.*

/** The place of a file or a folder on the computer, for example `/Users/me/한글 파일.txt`. It exists only on the desktop,
  * because a browser gives no paths. [[PickedFile]] works on both.
  *
  * On the desktop, an app can use `java.nio.file.Paths.get(path.value)` in an effect.
  *
  * macOS can give the name of a file in a decomposed form: `한` is then the 3 characters `ㅎ`, `ㅏ` and `ㄴ`. It looks the
  * same, and it opens the same file, but it is not equal to a `한` in the source code. Use `java.text.Normalizer` before
  * you compare it.
  *
  * @author Kevin Lee
  * @since 2026-12-31
  */
type FilePath = FilePath.Type
object FilePath extends Newtype[String], CatsEqShow[String] {

  extension (path: FilePath) {

    /** The part after the last `/`, for example `한글 파일.txt`. */
    def name: String = path.value.split('/').lastOption.getOrElse(path.value)
  }
}
