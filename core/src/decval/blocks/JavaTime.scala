/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.time.{
  DateTimeException,
  Duration,
  Instant,
  LocalDate,
  LocalDateTime,
  LocalTime,
  OffsetDateTime,
  ZoneId,
  ZonedDateTime
}
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor

import scala.concurrent.duration.FiniteDuration
import scala.util.Try

/**
 * Dates and times as text, each with the format the reader names: `localDate(formatter)` builds a
 * decoder, `isoLocalDate` is the ISO 8601 one, and likewise for every type here. Two formats in one
 * model are two types, each with its own decoder.
 */
trait JavaTime extends ValueModel { this: Strings =>

  private def temporal[A](name: String, formatter: DateTimeFormatter)(
    from: TemporalAccessor => A
  ): Decoder[A] =
    string.emap(text =>
      try Right(formatter.parse(text, from(_)))
      catch {
        case _: DateTimeException => Left(DecodeError.Invalid(s"string is not a valid $name"))
      }
    )

  /**
   * A local date in the given format.
   */
  final def localDate(formatter: DateTimeFormatter): Decoder[LocalDate] =
    temporal("date", formatter)(LocalDate.from)

  /**
   * A local date as ISO 8601, `2024-02-29`.
   */
  lazy val isoLocalDate: Decoder[LocalDate] =
    temporal("ISO local date", DateTimeFormatter.ISO_LOCAL_DATE)(LocalDate.from)

  /**
   * A local date-time in the given format.
   */
  final def localDateTime(formatter: DateTimeFormatter): Decoder[LocalDateTime] =
    temporal("date-time", formatter)(LocalDateTime.from)

  /**
   * A local date-time as ISO 8601, `2024-02-29T12:30:00`.
   */
  lazy val isoLocalDateTime: Decoder[LocalDateTime] =
    temporal("ISO local date-time", DateTimeFormatter.ISO_LOCAL_DATE_TIME)(LocalDateTime.from)

  /**
   * A local time in the given format.
   */
  final def localTime(formatter: DateTimeFormatter): Decoder[LocalTime] =
    temporal("time", formatter)(LocalTime.from)

  /**
   * A local time as ISO 8601, `12:30:00`.
   */
  lazy val isoLocalTime: Decoder[LocalTime] =
    temporal("ISO local time", DateTimeFormatter.ISO_LOCAL_TIME)(LocalTime.from)

  /**
   * A date-time with an offset in the given format.
   */
  final def offsetDateTime(formatter: DateTimeFormatter): Decoder[OffsetDateTime] =
    temporal("offset date-time", formatter)(OffsetDateTime.from)

  /**
   * A date-time with an offset as ISO 8601, `2024-02-29T12:30:00+09:00`.
   */
  lazy val isoOffsetDateTime: Decoder[OffsetDateTime] =
    temporal("ISO offset date-time", DateTimeFormatter.ISO_OFFSET_DATE_TIME)(OffsetDateTime.from)

  /**
   * A date-time in a zone, in the given format.
   */
  final def zonedDateTime(formatter: DateTimeFormatter): Decoder[ZonedDateTime] =
    temporal("zoned date-time", formatter)(ZonedDateTime.from)

  /**
   * A date-time in a zone as ISO 8601, `2024-02-29T12:30:00+09:00[Asia/Seoul]`.
   */
  lazy val isoZonedDateTime: Decoder[ZonedDateTime] =
    temporal("ISO zoned date-time", DateTimeFormatter.ISO_ZONED_DATE_TIME)(ZonedDateTime.from)

  /**
   * An instant in the given format; the formatter must carry or imply an offset.
   */
  final def instant(formatter: DateTimeFormatter): Decoder[Instant] =
    temporal("instant", formatter)(Instant.from)

  /**
   * An instant as ISO 8601 in UTC, `2024-02-29T03:30:00Z`.
   */
  lazy val isoInstant: Decoder[Instant] =
    temporal("ISO instant", DateTimeFormatter.ISO_INSTANT)(Instant.from)

  /**
   * A zone by region or offset id, `Asia/Seoul` or `+09:00`.
   */
  lazy val zoneId: Decoder[ZoneId] =
    string.emap(text =>
      Try(ZoneId.of(text)).toOption.toRight(DecodeError.Invalid("string is not a valid zone id"))
    )

  /**
   * A duration in ISO 8601, `PT1H30M`.
   */
  lazy val javaDuration: Decoder[Duration] =
    string.emap(text =>
      Try(Duration.parse(text)).toOption
        .toRight(DecodeError.Invalid("string is not a valid ISO duration"))
    )

  /**
   * A finite duration in Scala's spelling, `90 seconds` or `1.5h`; infinite durations are errors.
   */
  lazy val finiteDuration: Decoder[FiniteDuration] =
    string.emap(text =>
      Try(scala.concurrent.duration.Duration(text)).toOption.collect {
        case finite: FiniteDuration => finite
      }
        .toRight(DecodeError.Invalid("string is not a valid finite duration"))
    )

}
