/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import zio.{ Chunk, Duration, NonEmptyChunk }

import scala.util.Try

/**
 * `Chunk[A]` as an array.
 */
trait ZIOChunk extends ValueModel { this: Arrays =>

  /**
   * Chunks of any element decoder.
   */
  def chunk[A](element: Decoder[A]): Decoder[Chunk[A]] =
    vector(element).emap(values => Right(Chunk.fromIterable(values)))

  /**
   * Chunks with at least one element; an empty array is a decode error.
   */
  def nonEmptyChunk[A](element: Decoder[A]): Decoder[NonEmptyChunk[A]] =
    vector(element).emap(values =>
      NonEmptyChunk.fromIterableOption(values).toRight(DecodeError.Invalid("array is empty"))
    )

}

/**
 * `zio.Duration` as a string in Scala (`"30 seconds"`) or ISO-8601 (`"PT30S"`) form.
 * `Duration.Infinity` is read only from Scala's spellings of positive infinity (`"Inf"`) or as the
 * ISO form it encodes to; negative infinity, `Duration.Undefined` and magnitudes beyond ZIO's range
 * are rejected.
 */
trait ZIODuration extends ValueModel { this: Strings =>

  /**
   * ZIO durations in Scala's spelling (`90 seconds`) or ISO 8601 (`PT90S`); `Inf` for infinity.
   */
  lazy val duration: Decoder[Duration] =
    string.emap { value =>
      Try(scala.concurrent.duration.Duration(value))
        .filter(
          _.isFinite || Set("Inf", "PlusInf", "+Inf", "Duration.Inf")(
            value.filterNot(_.isWhitespace)
          )
        )
        .map(Duration.fromScala)
        .orElse(
          Try(java.time.Duration.parse(value)).filter(_.abs.compareTo(Duration.Infinity) <= 0)
        )
        .toOption
        .toRight(DecodeError.Invalid("string is not a valid duration"))
    }

}

/**
 * Bytes as a ZIO `Chunk`, for models with the `Bytes` block.
 */
trait ZIOBytes extends ValueModel { this: Bytes =>

  /**
   * Bytes as a chunk.
   */
  lazy val byteChunk: Decoder[Chunk[Byte]] =
    bytes.emap(value => Right(Chunk.fromIterable(value)))

}

/**
 * Both ZIO decoder blocks; one trait per self-type so a model without arrays can still take
 * `ZIODuration`.
 */
trait ZIODecoders extends ZIOChunk with ZIODuration { this: Arrays & Strings => }
