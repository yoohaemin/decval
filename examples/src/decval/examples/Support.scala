/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.examples

import java.net.URI
import scala.util.Try

import zio.{ Runtime, Unsafe, ZIO }

import decval.*

/**
 * A validated port number; the decoder below is where the range check lives.
 */
opaque type Port = Int

/**
 * Port construction with the range check; the decoder in `ServiceDecoders` goes through it.
 */
object Port {

  /**
   * A port in 1 to 65535, or a decode error.
   */
  def parse(value: Int): Either[DecodeError, Port] =
    Either.cond(
      value >= 1 && value <= 65535,
      value,
      DecodeError.Invalid("port must be between 1 and 65535")
    )

  /**
   * The port's number.
   */
  extension (port: Port) def value: Int = port

}

/**
 * Application decoders as a block: declared once, mixed into every model the types flow through.
 */
trait ServiceDecoders extends ValueModel { this: Strings & Numbers =>

  /**
   * A port in 1 to 65535.
   */
  lazy val port: Decoder[Port] = int.emap(Port.parse)

  /**
   * A URI that has a scheme.
   */
  lazy val absoluteUri: Decoder[URI] =
    uri.emap(value =>
      Either.cond(value.getScheme != null, value, DecodeError.Invalid("URI is not absolute"))
    )

}

/**
 * Shared helpers for the examples: running ZIO effects and printing a provenance report.
 */
object Support {

  /**
   * Runs an effect for a demo's main method.
   */
  def unsafeRun[E, A](effect: ZIO[Any, E, A]): A =
    Unsafe.unsafe(implicit unsafe => Runtime.default.unsafe.run(effect).getOrThrowFiberFailure())

  /**
   * One line per field: value or redaction marker, and the winning source.
   */
  def report(loaded: Loaded[?], readableSensitiveFields: Set[String] = Set.empty): Vector[String] =
    Inspection.safe(loaded, readableSensitiveFields).map { field =>
      s"${field.field} = ${field.value.render}  (from ${field.source.ref.label})"
    }

}
