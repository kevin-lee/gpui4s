package gpui4s.core

/** The types that a border, a radius and a text size accept: [[Pixels]], [[Rems]] and [[AbsoluteLength]].
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
trait ToAbsoluteLength[A] {
  extension (a: A) def toAbsoluteLength: AbsoluteLength
}
object ToAbsoluteLength {

  given pixelsToAbsoluteLength: ToAbsoluteLength[Pixels] with {
    extension (a: Pixels) override def toAbsoluteLength: AbsoluteLength = AbsoluteLength.InPixels(a)
  }

  given remsToAbsoluteLength: ToAbsoluteLength[Rems] with {
    extension (a: Rems) override def toAbsoluteLength: AbsoluteLength = AbsoluteLength.InRems(a)
  }

  given absoluteLengthToAbsoluteLength: ToAbsoluteLength[AbsoluteLength] with {
    extension (a: AbsoluteLength) override def toAbsoluteLength: AbsoluteLength = a
  }
}

/** The types that a padding and a gap accept: the ones of [[ToAbsoluteLength]], [[Fraction]] and [[DefiniteLength]]. */
trait ToDefiniteLength[A] {
  extension (a: A) def toDefiniteLength: DefiniteLength
}
object ToDefiniteLength {

  given absoluteToDefiniteLength[A: ToAbsoluteLength]: ToDefiniteLength[A] with {
    extension (a: A) override def toDefiniteLength: DefiniteLength = DefiniteLength.Absolute(a.toAbsoluteLength)
  }

  given fractionToDefiniteLength: ToDefiniteLength[Fraction] with {
    extension (a: Fraction) override def toDefiniteLength: DefiniteLength = DefiniteLength.Relative(a)
  }

  given definiteLengthToDefiniteLength: ToDefiniteLength[DefiniteLength] with {
    extension (a: DefiniteLength) override def toDefiniteLength: DefiniteLength = a
  }
}

/** The types that a size and a margin accept: the ones of [[ToDefiniteLength]] and [[Length]]. */
trait ToLength[A] {
  extension (a: A) def toLength: Length
}
object ToLength {

  given definiteToLength[A: ToDefiniteLength]: ToLength[A] with {
    extension (a: A) override def toLength: Length = Length.Definite(a.toDefiniteLength)
  }

  given lengthToLength: ToLength[Length] with {
    extension (a: Length) override def toLength: Length = a
  }
}
