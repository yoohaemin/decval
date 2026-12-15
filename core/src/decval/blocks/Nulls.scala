/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * Null, and with it `Option`: `None` is `NullValue`, declared as `Optional(inner)`.
 */
trait Nulls extends ValueModel {

  /**
   * The null value: present, but carrying nothing.
   */
  case object NullValue extends ValueCase(NullType) {

    /**
     * `null`.
     */
    def render: String = "null"

  }

  /**
   * The type of null alone.
   */
  case object NullType
      extends TypeCase(
        "null",
        text => Either.cond(text == "null", NullValue, DecodeError.Invalid("text is not 'null'"))
      )

  /**
   * The type of `inner` or null: what an `Option[A]` decoder declares.
   */
  final case class Optional(inner: ValueType)
      extends TypeCase(s"optional($inner)", Nulls.this.fromText(_, inner)) {

    override private[decval] def omittedMember: Option[Value] = Some(NullValue)

  }

  /**
   * This block's value case joins the model's `Value`.
   */
  type Value >: NullValue.type <: ValueCase

  /**
   * This block's type case joins the model's `ValueType`.
   */
  type ValueType >: NullType.type | Optional <: TypeCase

  /**
   * Decodes null as `None`. Inside `product`, an omitted member also decodes as `None`. A missing
   * source key still gives `NotFound`, so `orElse` can try another source. In flat text, `null` is
   * ordinary text: `option(string)` gives `Some("null")` and `option(int)` fails.
   */
  def option[A](inner: Decoder[A]): Decoder[Option[A]] =
    Decoder.instance(Optional(inner.valueType)) {
      case NullValue => Right(None)
      case other     => inner.decode(other).map(Some(_))
    }

}
