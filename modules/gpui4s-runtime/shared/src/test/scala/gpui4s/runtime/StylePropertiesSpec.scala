package gpui4s.runtime

import cats.syntax.all.*
import gpui4s.core.*
import gpui4s.protocol.*
import hedgehog.*
import hedgehog.runner.*

/** @author Kevin Lee
  * @since 2026-12-29
  */
object StylePropertiesSpec extends Properties {

  override def tests: List[Test] = List(
    property("each field of a style becomes the property with its name and its value", testNames),
    property("the properties of a style are in the order of the protocol, and none is lost", testOrder),
    property("the commands change the previous properties to the next ones", testCommands),
    example("a style that does not change gives no command", testNoChange),
  )

  private val id: NodeId = NodeId(1L)

  private def fieldName(name: String): String = name.stripSuffix("Value").capitalize

  def testNames: Property =
    for {
      style <- CoreGens.genStyle.log("style")
    } yield {
      val fields = style
        .productElementNames
        .toList
        .zip(style.productIterator.toList)
        .collect { case (name, Some(value)) => (fieldName(name), value) }
      StyleProperties.of(style).map(property => (property.name.show, property.productElement(0))) ==== fields
    }

  def testOrder: Property =
    for {
      style <- CoreGens.genStyle.log("style")
    } yield {
      val codes = StyleProperties.of(style).map(_.name.code)
      Result.all(
        List(
          codes ==== codes.sorted,
          codes.length ==== style.productIterator.count {
            case Some(_) => true
            case _ => false
          },
        )
      )
    }

  def testCommands: Property =
    for {
      previous <- CoreGens.genStyle.log("previous")
      next     <- CoreGens.genStyle.log("next")
    } yield {
      def table(style: Style): Map[StylePropertyName, StyleProperty] =
        StyleProperties.of(style).map(property => property.name -> property).toMap
      val commands                                                   = StyleProperties.commands(id, previous, next)
      val result                                                     = commands.foldLeft(table(previous)) {
        case (table, Command.ClearStyle(_, _, names)) => table -- names
        case (table, Command.SetStyle(_, _, properties)) =>
          table ++ properties.map(property => property.name -> property)
        case (table, _) => table
      }
      val sent = commands.collect { case Command.SetStyle(_, _, properties) => properties }.flatten
      Result.all(
        List(
          result ==== table(next),
          Result
            .assert(sent.forall(property => !table(previous).get(property.name).contains(property)))
            .log("not needed"),
        )
      )
    }

  def testNoChange: Result =
    StyleProperties.commands(id, Style.empty.flex.gap(8.px), Style.empty.flex.gap(8.px)) ==== List.empty

}
