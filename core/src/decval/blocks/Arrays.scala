/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * The array case: an ordered sequence of this model's values, and decoders for Scala collections of
 * decoder-able elements.
 */
trait Arrays extends ValueModel {

  /**
   * An array of values.
   */
  final case class ArrayValue(value: Vector[Value]) extends ValueCase(ArrayType) {

    /**
     * Elements rendered in order: `[1, 2]`.
     */
    def render: String = value.map(_.render).mkString("[", ", ", "]")

  }

  /**
   * The array type; it has no text form.
   */
  case object ArrayType extends TypeCase("array")

  /**
   * This block's value case joins the model's `Value`.
   */
  type Value >: ArrayValue <: ValueCase

  /**
   * This block's type case joins the model's `ValueType`.
   */
  type ValueType >: ArrayType.type <: TypeCase

  /**
   * Vectors of any decoder-able element; the array type is declared, elements decode with their own
   * decoder.
   */
  def vector[A](element: Decoder[A]): Decoder[Vector[A]] =
    Decoder.instance(ArrayType) { case ArrayValue(values) =>
      Decoder.decodeAll(values.view.zipWithIndex) { (value, index) =>
        element.decode(value).left.map(DecodeError.At(DecodeSegment.Index(index), _))
      }
    }

  /**
   * Sets of any element decoder; decoding deduplicates.
   */
  def set[A](element: Decoder[A]): Decoder[Set[A]] =
    vector(element).emap(values => Right(values.toSet))

  /**
   * Lists of any element decoder.
   */
  def list[A](element: Decoder[A]): Decoder[List[A]] =
    vector(element).emap(values => Right(values.toList))

  /**
   * Vectors with at least one element; an empty array is a decode error.
   */
  def nonEmptyVector[A](element: Decoder[A]): Decoder[Vector[A]] =
    vector(element).emap(values =>
      Either.cond(values.nonEmpty, values, DecodeError.Invalid("array is empty"))
    )

}
