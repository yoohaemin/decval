/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.util.Base64

import scala.util.Try

/**
 * The bytes case: binary values such as keys, certificates and binary secrets, handed over as bytes
 * by sources that have them and read from base64 text by the others. A bytes value renders as its
 * length, never its content. Declare bytes fields `sensitive` unless they are not; the block does
 * not assume it. A JSON-shaped model with this block supplies `renderExtra` to render bytes as
 * base64.
 */
trait Bytes extends ValueModel {

  /**
   * Bytes, immutable so equality and hashing hold; shown as a length, never as content.
   */
  final case class BytesValue(value: Vector[Byte]) extends ValueCase(BytesType) {

    override def toString: String = s"BytesValue(${value.length} bytes)"

    /**
     * The length only, never the content: `<5 bytes>`.
     */
    def render: String = s"<${value.length} bytes>"

  }

  /**
   * The bytes type, read from base64 text.
   */
  case object BytesType
      extends TypeCase(
        "bytes",
        text =>
          Try(Base64.getDecoder.decode(text)).toOption
            .map(decoded => BytesValue(decoded.toVector))
            .toRight(DecodeError.Invalid("text is not valid base64"))
      )

  /**
   * This block's value case joins the model's `Value`.
   */
  type Value >: BytesValue <: ValueCase

  /**
   * This block's type case joins the model's `ValueType`.
   */
  type ValueType >: BytesType.type <: TypeCase

  /**
   * Bytes as an immutable vector with content equality.
   */
  lazy val bytes: Decoder[Vector[Byte]] =
    Decoder.instance(BytesType) { case BytesValue(value) => Right(value) }

  /**
   * Bytes as a mutable array: a fresh copy per decode, so a caller cannot alter the recorded value.
   */
  lazy val byteArray: Decoder[Array[Byte]] =
    bytes.emap(value => Right(value.toArray))

}
