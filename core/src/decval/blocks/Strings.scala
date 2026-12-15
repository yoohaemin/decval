/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.net.{ InetAddress, URI }
import java.nio.file.Path
import java.util.UUID

import scala.util.Try

import scala.quoted.*
import scala.deriving.Mirror

/**
 * The string case, its decoder, and the enum derivation; every string reads from text as itself.
 */
trait Strings extends ValueModel {

  /**
   * A string.
   */
  final case class StringValue(value: String) extends ValueCase(StringType) {

    /**
     * Quoted, with quotes, backslashes and every control character escaped.
     */
    def render: String = internal.Quoted(value)

  }

  /**
   * The string type; text reads as itself.
   */
  case object StringType extends TypeCase("string", text => Right(StringValue(text)))

  /**
   * This block's value case joins the model's `Value`.
   */
  type Value >: StringValue <: ValueCase

  /**
   * This block's type case joins the model's `ValueType`.
   */
  type ValueType >: StringType.type <: TypeCase

  /**
   * Strings.
   */
  lazy val string: Decoder[String] =
    Decoder.instance(StringType) { case StringValue(value) => Right(value) }

  private def parsed[A](name: String)(parse: String => A): Decoder[A] =
    string.emap(text =>
      Try(parse(text)).toOption.toRight(DecodeError.Invalid(s"string is not a valid $name"))
    )

  /**
   * UUIDs in their canonical text form.
   */
  lazy val uuid: Decoder[UUID] =
    string.emap(text =>
      Try(UUID.fromString(text)).toOption
        .filter(_.toString.equalsIgnoreCase(text))
        .toRight(DecodeError.Invalid("string is not a valid UUID"))
    )

  /**
   * URIs, absolute or relative; `uri.emap` to require a scheme.
   */
  lazy val uri: Decoder[URI] = parsed("URI")(new URI(_))

  /**
   * File system paths on the default file system; the path need not exist.
   */
  lazy val path: Decoder[Path] = parsed("path")(Path.of(_))

  /**
   * IP addresses written as literals, v4 or v6. Caution: host names are rejected rather than
   * resolved, so loading never performs a DNS lookup.
   */
  lazy val inetAddress: Decoder[InetAddress] = {
    // IPv4 is built from its octets, which never resolves; text with a colon is an IPv6 literal to
    // the JDK, which parses it and never looks it up.
    val octet                                 = """0|[1-9][0-9]{0,2}"""
    def v4(text: String): Option[InetAddress] =
      Option
        .when(text.matches(s"($octet)(\\.($octet)){3}"))(text.split('.').map(_.toInt))
        .filter(_.forall(_ <= 255))
        .map(octets => InetAddress.getByAddress(octets.map(_.toByte)))
    def v6(text: String): Option[InetAddress] =
      Option
        .when(text.contains(':') && text.matches("""[0-9A-Fa-f:.]+"""))(text)
        .flatMap(literal => Try(InetAddress.getByName(literal)).toOption)
    string.emap(text =>
      v4(text).orElse(v6(text)).toRight(DecodeError.Invalid("string is not an IP address literal"))
    )
  }

  /**
   * A singleton enum by its case names: `enumOf[Mode]` reads `"Enabled"` as `Mode.Enabled`. Every
   * case must be a singleton; the error names the accepted labels, never the configured value.
   */
  inline def enumOf[A](using mirror: Mirror.SumOf[A]): Decoder[A] = {
    val cases   = casesOf[A, mirror.MirroredElemLabels, mirror.MirroredElemTypes]
    val byLabel = cases.toMap
    val unknown = DecodeError.Invalid(s"string is not one of: ${cases.map(_._1).mkString(", ")}")
    string.emap(byLabel.get(_).toRight(unknown))
  }

  private inline def casesOf[A, Labels <: Tuple, Elements <: Tuple]: List[(String, A)] =
    ${ EnumCases.derive[A, Labels, Elements] }

}

private object EnumCases {

  /**
   * Walk both mirror tuples during one expansion, regardless of the caller's inline depth.
   */
  def derive[A: Type, Labels <: Tuple: Type, Elements <: Tuple: Type](using
    Quotes
  ): Expr[List[(String, A)]] = {
    import quotes.reflect.report
    val entries                           = List.newBuilder[Expr[(String, A)]]
    def collect[L: Type, E: Type](): Unit = (Type.of[L], Type.of[E]) match {
      case ('[EmptyTuple], '[EmptyTuple])               => ()
      case ('[label *: labels], '[element *: elements]) =>
        val name = Type
          .valueOfConstant[label]
          .collect { case text: String => text }
          .getOrElse(report.errorAndAbort("Expected a constant enum case name"))
        if (!(quotes.reflect.TypeRepr.of[element] <:< quotes.reflect.TypeRepr.of[Singleton]))
          report.errorAndAbort(
            s"enumOf requires singleton cases: $name takes parameters in ${Type.show[A]}"
          )
        val value = Expr
          .summon[ValueOf[element]]
          .getOrElse(
            report.errorAndAbort(s"enumOf requires singleton cases: $name has no ValueOf")
          )
        val widen = Expr
          .summon[element <:< A]
          .getOrElse(
            report.errorAndAbort(s"$name is not a case of ${Type.show[A]}")
          )
        entries += '{ (${ Expr(name) }, $widen($value.value)) }
        collect[labels, elements]()
      case _ => report.errorAndAbort("Expected matching enum case labels and types")
    }
    collect[Labels, Elements]()
    Expr.ofList(entries.result())
  }

}
