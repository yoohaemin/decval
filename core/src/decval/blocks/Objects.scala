/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import scala.compiletime.constValueTuple
import scala.deriving.Mirror

import scala.collection.immutable.VectorMap

/**
 * The object case: an ordered map from string keys to this model's values, decoders for maps and
 * case classes, and the product derivation.
 */
trait Objects extends ValueModel {

  /**
   * Members in insertion order, one value per key.
   */
  final case class ObjectValue(value: VectorMap[String, Value]) extends ValueCase(ObjectType) {

    /**
     * Fields rendered in order, keys quoted: `{"host": "db", "port": 5432}`.
     */
    def render: String =
      value
        .map((key, field) => s"${internal.Quoted(key)}: ${field.render}")
        .mkString("{", ", ", "}")

  }

  /**
   * The object type; it has no text form.
   */
  case object ObjectType extends TypeCase("object")

  /**
   * This block's value case joins the model's `Value`.
   */
  type Value >: ObjectValue <: ValueCase

  /**
   * This block's type case joins the model's `ValueType`.
   */
  type ValueType >: ObjectType.type <: TypeCase

  /**
   * Maps with decoder-able keys and values; the result iterates in source order.
   */
  def mapOf[K, A](key: TextDecoder[K], value: Decoder[A]): Decoder[VectorMap[K, A]] =
    Decoder.instance(ObjectType) { case ObjectValue(values) =>
      Decoder
        .decodeAll(values) { (rawKey, rawValue) =>
          for {
            decodedKey <- key(rawKey)
            decoded    <- value.decode(rawValue)
          } yield decodedKey -> decoded
        }
        .map(VectorMap.from)
        .filterOrElse(_.size == values.size, DecodeError.Invalid("object contains duplicate keys"))
    }

  /**
   * Object keys as text.
   */
  lazy val stringKey: TextDecoder[String] = Right(_)

  /**
   * Object keys as integers.
   */
  lazy val intKey: TextDecoder[Int] =
    _.toIntOption.toRight(DecodeError.Invalid("object key is not a valid Int"))

  /**
   * A case class from an object, one decoder per field in declaration order, checked against the
   * class: `product[Settings](string, boolean, vector(int), enumOf[Mode])`. A one-field class takes
   * `Tuple1(decoder)`. An omitted member with an `option` decoder is decoded as null. Missing
   * required members and unknown names are errors.
   */
  inline def product[A](using
    mirror: Mirror.ProductOf[A]
  )(
    decoders: Tuple.Map[mirror.MirroredElemTypes, Decoder]
  ): Decoder[A] =
    productDecoder(
      constValueTuple[mirror.MirroredElemLabels].toList.map(_.asInstanceOf[String]),
      decoders.toList.map(_.asInstanceOf[Decoder[Any]])
    )(array => mirror.fromProduct(Tuple.fromArray(array)))

  private def productDecoder[A](labels: List[String], decoders: List[Decoder[Any]])(
    build: Array[Any] => A
  ): Decoder[A] = {
    val fields   = labels.zip(decoders)
    val known    = labels.toSet
    val defaults = fields.flatMap { (label, decoder) =>
      decoder.valueType.omittedMember.map(label -> _)
    }.toMap
    val required = labels.filterNot(defaults.contains)
    Decoder.instance(ObjectType) { case ObjectValue(values) =>
      // Only declared labels are safe to name. Extra keys come from the input.
      val missing = required.filterNot(values.contains)
      if (missing.nonEmpty)
        Left(DecodeError.Invalid(s"object is missing fields: ${missing.mkString(", ")}"))
      else if (!values.keysIterator.forall(known))
        Left(DecodeError.Invalid("object contains unknown fields"))
      else
        Decoder
          .decodeAll(fields) { (label, decoder) =>
            val value = values.getOrElse(label, defaults(label))
            decoder.decode(value).left.map(DecodeError.At(DecodeSegment.Field(label), _))
          }
          .map(decoded => build(decoded.toArray))
    }
  }

}
