package gpui4s.core

import cats.syntax.all.*

import scala.quoted.*

/** The place in the source code where `memo` is called. The compiler makes it.
  *
  * 2 calls of `memo` can have an equal dependency and different functions. The runtime cannot compare functions, so it
  * compares the places. The place also proves that 2 dependencies have the same type.
  *
  * A generic function that calls `memo` with a value of its type parameter `A` needs `(using MemoSite[A])`, so that the
  * place is the one where the type is known. The compiler reports a missing one.
  *
  * @author Kevin Lee
  * @since 2026-12-29
  */
final class MemoSite[D] private (private val place: String)
object MemoSite {

  extension [D](site: MemoSite[D]) {
    def isSamePlace(other: MemoSite[?]): Boolean = site.place === other.place
  }

  /** Only the macro uses it. A wrong place can give a wrong view. */
  def unsafeOf[D](place: String): MemoSite[D] = new MemoSite(place)

  inline given here[D]: MemoSite[D] = ${ hereImpl[D] }

  private def hereImpl[D: Type](using quotes: Quotes): Expr[MemoSite[D]] = {
    import quotes.reflect.*

    @SuppressWarnings(Array("org.wartremover.warts.Recursion"))
    def hasTypeParameter(repr: TypeRepr): Boolean = repr.dealias match {
      case AppliedType(constructor, arguments) => hasTypeParameter(constructor) || arguments.exists(hasTypeParameter)
      case AndType(left, right) => hasTypeParameter(left) || hasTypeParameter(right)
      case OrType(left, right) => hasTypeParameter(left) || hasTypeParameter(right)
      case other => other.typeSymbol.isTypeParam
    }

    if (hasTypeParameter(TypeRepr.of[D])) {
      val name = Type.show[D]
      report.errorAndAbort(
        s"memo does not know the type $name here. Add `(using gpui4s.core.MemoSite[$name])` to the function, " +
          "so that its caller gives the place."
      )
    } else {
      val position = Position.ofMacroExpansion
      /* The name of the owner and not the path of the file, so that an app does not have the folders of the machine
       * that compiled it.
       */
      val place    =
        s"${Symbol.spliceOwner.owner.fullName}@${position.sourceFile.name}:${position.start.show}"
      '{ MemoSite.unsafeOf[D](${ Expr(place) }) }
    }
  }

}
