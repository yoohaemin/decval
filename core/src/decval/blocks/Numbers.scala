/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import scala.util.Try

// Bound exponent amplification without limiting the precision supplied by the caller.
private[decval] val maxDecimalPadding = 4096

/**
 * The number interface. Implementations choose the representation (`BigDecimalNumbers`,
 * `DoubleNumbers`); decoders are written once against `toBigDecimal` and the `number` constructors.
 */
trait Numbers extends ValueModel {

  /**
   * A number, whatever precision the model keeps; `toBigDecimal` is the common view.
   */
  abstract class NumberValue extends ValueCase(NumberType) {

    /**
     * The number as a decimal, whatever the model's precision.
     */
    def toBigDecimal: BigDecimal

    /**
     * The decimal, without a trailing exponent for ordinary magnitudes.
     */
    final def render: String = {
      val decimal = toBigDecimal.bigDecimal
      // Removing trailing zeros can underflow the scale at the extreme end of the exponent range.
      if (decimal.signum == 0) "0"
      else if (decimal.scale.toLong - decimal.precision < Int.MinValue) decimal.toString
      else {
        val plain = decimal.stripTrailingZeros
        if (plain.scale <= 0 && plain.precision.toLong - plain.scale <= 30) plain.toPlainString
        else plain.toString
      }
    }

  }

  /**
   * Pattern matching on any number by its `BigDecimal` view.
   */
  object NumberValue {

    /**
     * A number in this model's representation; may round or saturate per the block.
     */
    def apply(value: BigDecimal): NumberValue = number(value)

    /**
     * The number's `BigDecimal` view.
     */
    def unapply(value: NumberValue): Some[BigDecimal] = Some(value.toBigDecimal)

  }

  /**
   * The number type, read from decimal text into the model's representation.
   */
  case object NumberType extends TypeCase("number", number(_).left.map(DecodeError.Invalid(_)))

  /**
   * This block's value case joins the model's `Value`.
   */
  type Value >: NumberValue <: ValueCase

  /**
   * This block's type case joins the model's `ValueType`.
   */
  type ValueType >: NumberType.type <: TypeCase

  /**
   * A lexeme from text or JSON, read with the `BigDecimal` grammar by every representation.
   */
  protected final def number(text: String): Either[String, NumberValue] =
    Try(BigDecimal(text)).toOption.flatMap(represent).toRight("text is not a valid number")

  /**
   * The value read from text, or `None` if this representation cannot hold it.
   */
  protected def represent(value: BigDecimal): Option[NumberValue]

  /**
   * Constructs a native number value; the implementation decides whether this is exact.
   */
  protected def number(value: BigDecimal): NumberValue

  /**
   * Numbers as `BigDecimal`; exact for `BigDecimalNumbers`, rounded for `DoubleNumbers`.
   */
  lazy val bigDecimal: Decoder[BigDecimal] =
    Decoder.instance(NumberType) { case NumberValue(value) => Right(value) }

  private def integral[A](name: String)(read: BigDecimal => Option[A]): Decoder[A] =
    bigDecimal.emap(value =>
      read(value).toRight(DecodeError.Invalid(s"number is not a valid $name"))
    )

  /**
   * Integers; a number that is not an exact `Int` is a decode error.
   */
  lazy val int: Decoder[Int] =
    integral("Int")(value => Option.when(value.isValidInt)(value.toInt))

  /**
   * Longs; a number that is not an exact `Long` is a decode error.
   */
  lazy val long: Decoder[Long] =
    integral("Long")(value => Option.when(value.isValidLong)(value.toLong))

  /**
   * Shorts; a number that is not an exact `Short` is a decode error.
   */
  lazy val short: Decoder[Short] =
    integral("Short")(value => Option.when(value.isValidShort)(value.toShort))

  /**
   * Bytes as numbers; a number that is not an exact `Byte` is a decode error. Binary data is the
   * `Bytes` block, not this.
   */
  lazy val byte: Decoder[Byte] =
    integral("Byte")(value => Option.when(value.isValidByte)(value.toByte))

  /**
   * Whole numbers of arbitrary precision. Expanding an exponent may add at most 4096 zeros.
   */
  lazy val bigInt: Decoder[BigInt] =
    integral("BigInt") { value =>
      if (value.signum == 0) Some(BigInt(0))
      else if (value.scale < -maxDecimalPadding || value.scale >= value.precision) None
      else Option.when(value.isWhole)(value.toBigInt)
    }

  /**
   * Doubles, rounded to the nearest; a number beyond the double range is a decode error.
   */
  lazy val double: Decoder[Double] =
    integral("Double")(value => Some(value.toDouble).filter(_.isFinite))

  /**
   * Floats, rounded to the nearest; a number beyond the float range is a decode error.
   */
  lazy val float: Decoder[Float] =
    integral("Float")(value => Some(value.toFloat).filter(_.isFinite))

}

/**
 * Keeps every digit of the source text.
 */
trait BigDecimalNumbers extends Numbers {

  /**
   * A number kept exactly.
   */
  final case class BigDecimalValue(value: BigDecimal) extends NumberValue {

    override def toBigDecimal = value

  }

  // No `override`: mixing two number blocks must stay the compile error "inherits conflicting
  // members", which `override` would silence.
  /**
   * Every decimal is representable exactly.
   */
  protected def represent(value: BigDecimal): Option[NumberValue] = Some(
    BigDecimalValue(value)
  )

  /**
   * The decimal as is.
   */
  protected def number(value: BigDecimal): NumberValue = BigDecimalValue(value)

}

/**
 * Rounds to IEEE 754 double; `Long` values beyond 2^53 lose precision on the way in. Text must be
 * finite as a double; `NumberValue(decimal)` beyond the double range saturates to the largest
 * finite double.
 */
trait DoubleNumbers extends Numbers {

  // Private, so only `represent` and `number` build one, and both keep the value finite.
  private final case class DoubleValue(value: Double) extends NumberValue {

    override def toBigDecimal = BigDecimal(value)

  }

  // No `override`, for the same conflicting-members guard as `BigDecimalNumbers`.
  /**
   * Only decimals finite as a double are representable.
   */
  protected def represent(value: BigDecimal): Option[NumberValue] =
    Some(value.toDouble).filter(_.isFinite).map(DoubleValue(_))

  /**
   * Rounds to double, saturating beyond the double range.
   */
  protected def number(value: BigDecimal): NumberValue =
    DoubleValue(value.toDouble.max(-Double.MaxValue).min(Double.MaxValue))

}
