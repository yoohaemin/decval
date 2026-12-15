/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * JSON text as a representation: the interface. Structured types read from text go to `parseJson`;
 * an implementation (decval-jsoniter) supplies the parser, so core stays dependency-free.
 */
trait JsonParsing extends ValueModel { this: Arrays & Objects =>

  /**
   * One JSON value, no trailing text, as this model's cases; numbers go through the model's number
   * block.
   */
  def parseJson(text: String): Either[DecodeError, Value]

  override def fromText(text: String, expected: ValueType): Either[DecodeError, Value] =
    expected match {
      // Any JSON value parses; only one of the requested kind is the answer.
      case ArrayType | ObjectType =>
        parseJson(text).filterOrElse(
          _.valueType == expected,
          DecodeError.Invalid(s"text is not a valid $expected")
        )
      case other => super.fromText(text, other)
    }

}
