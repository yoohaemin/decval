/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * The boolean case and its decoder; `true` and `false` from text.
 */
trait Booleans extends ValueModel {

  /**
   * A boolean.
   */
  final case class BooleanValue(value: Boolean) extends ValueCase(BooleanType) {

    /**
     * `true` or `false`.
     */
    def render: String = value.toString

  }

  /**
   * The boolean type, read from the text `true` or `false`.
   */
  case object BooleanType
      extends TypeCase(
        "boolean",
        text =>
          Either.cond(
            text == "true" || text == "false",
            BooleanValue(text == "true"),
            DecodeError.Invalid("text is not 'true' or 'false'")
          )
      )

  /**
   * This block's value case joins the model's `Value`.
   */
  type Value >: BooleanValue <: ValueCase

  /**
   * This block's type case joins the model's `ValueType`.
   */
  type ValueType >: BooleanType.type <: TypeCase

  /**
   * Booleans.
   */
  lazy val boolean: Decoder[Boolean] =
    Decoder.instance(BooleanType) { case BooleanValue(value) => Right(value) }

}
