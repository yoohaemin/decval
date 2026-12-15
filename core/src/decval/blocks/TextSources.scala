/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * The policy block of the flat representation: a text value is parsed to the decoder's declared
 * type before decoding, and any other value passes through. Resolution records hold the parsed
 * value.
 */
trait TextSources extends ValueModel { this: Strings =>

  override protected def coerce(raw: Value, expected: ValueType): Either[DecodeError, Value] =
    raw match {
      case StringValue(text) => fromText(text, expected)
      case other             => super.coerce(other, expected)
    }

  // Keep both overloads at the same inheritance level for Scala's curried overload resolution.
  override def source[F[+_]](label: String)(
    batch: Vector[String] => F[Either[Throwable, Map[String, SourceValue[Value]]]]
  ): Source[F] = super.source[F](label)(batch)

  /**
   * Reads text using the exact keys declared at each location. A lookup may return extra entries,
   * for example when it returns the entire environment.
   */
  def source[F[+_]](label: String)(
    lookup: Vector[String] => F[Either[Throwable, Map[String, String]]]
  )(using F: Access[F]): Source[F] =
    super.source[F](label)(keys =>
      F.map(lookup(keys))(_.map { found =>
        keys.flatMap(key => found.get(key).map(text => key -> SourceValue(StringValue(text)))).toMap
      })
    )

}
