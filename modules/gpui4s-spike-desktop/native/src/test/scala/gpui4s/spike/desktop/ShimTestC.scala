package gpui4s.spike.desktop

import scala.scalanative.unsafe.*

/** The test functions of the Rust shim. They exist only in the library that Cargo builds
  * with the feature `test-support` (`rust/gpui4s-shim-c/src/lib.rs`). They need no display.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
@extern
object ShimTestC {

  /** Opens the fixed element in a GPUI test window, waits for `pauseMillis` milliseconds inside the shim,
    * and simulates one click at the point (`x`, `y`) of the window content.
    *
    * It has `@blocking`, as `g4s_run` has, so that the callback into Scala comes from inside a `@blocking` call.
    */
  @name("g4s_test_click")
  @blocking
  def click(x: CFloat, y: CFloat, pauseMillis: CUnsignedInt): CInt = extern

  /** Panics inside the shim. The shim must catch the panic and return the status 1. */
  @name("g4s_test_panic")
  def panic(): CInt = extern

}

/** Functions of the C library of macOS that the tests use.
  *
  * @author Kevin Lee
  * @since 2026-12-20
  */
@extern
object MacOsC {

  /** Returns 1 when the calling thread is the main thread of the process. */
  @name("pthread_main_np")
  def isMainThread(): CInt = extern

}
