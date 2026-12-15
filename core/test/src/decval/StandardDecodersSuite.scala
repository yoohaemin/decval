/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.net.{ InetAddress, URI }
import java.nio.file.Path
import java.time.{ Duration, Instant, LocalDateTime, LocalTime, ZoneId }
import java.time.format.DateTimeFormatter
import java.util.UUID

import scala.concurrent.duration.DurationInt

import munit.FunSuite

final class StandardDecodersSuite extends FunSuite {

  import TestModel.*

  private def ok[A](decoder: Decoder[A], value: Value, expected: A) =
    assertEquals(decoder.decode(value), Right(expected))

  private def bad[A](decoder: Decoder[A], value: Value) =
    assert(decoder.decode(value).isLeft, value)

  test("numbers: exact narrowing, wide integers, and finite floating point") {
    ok(short, NumberValue(BigDecimal(300)), 300.toShort)
    bad(short, NumberValue(BigDecimal(70000)))
    ok(byte, NumberValue(BigDecimal(-128)), Byte.MinValue)
    bad(byte, NumberValue(BigDecimal(128)))
    ok(
      bigInt,
      NumberValue(BigDecimal("123456789012345678901234567890")),
      BigInt("123456789012345678901234567890")
    )
    bad(bigInt, NumberValue(BigDecimal("1.5")))
    ok(double, NumberValue(BigDecimal("1.5")), 1.5)
    bad(double, NumberValue(BigDecimal("1e400")))
    ok(float, NumberValue(BigDecimal("0.25")), 0.25f)
    bad(float, NumberValue(BigDecimal("1e40")))
  }

  test("BigInt bounds exponent padding without limiting explicit digits") {
    ok(bigInt, NumberValue(BigDecimal("1e4096")), BigInt(10).pow(4096))
    val digits = "9" * 5000
    ok(bigInt, NumberValue(BigDecimal(digits)), BigInt(digits))
    ok(bigInt, NumberValue(BigDecimal("0e999999999")), BigInt(0))
    for (text <- List("1e4097", "-1e999999999", "1e-2147483647", "1e2147483647")) {
      val decimal = BigDecimal(text)
      ok(bigDecimal, NumberValue(decimal), decimal)
      assertEquals(
        bigInt.decode(NumberValue(decimal)),
        Left(DecodeError.Invalid("number is not a valid BigInt"))
      )
    }
  }

  test("rendering keeps extreme exponents compact even at the minimum decimal scale") {
    assertEquals(NumberValue(BigDecimal("1e2147483647")).render, "1E+2147483647")
    val extreme = BigDecimal(java.math.BigDecimal.valueOf(10L, Int.MinValue))
    assertEquals(NumberValue(extreme).render, "1.0E+2147483649")
  }

  test("text-shaped JDK types, and no DNS lookup for host names") {
    val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
    ok(uuid, StringValue(id.toString), id)
    bad(uuid, StringValue("1-2-3-4-5"))
    ok(uri, StringValue("https://example.com/a"), new URI("https://example.com/a"))
    bad(uri, StringValue("not a uri"))
    ok(path, StringValue("/var/run/app"), Path.of("/var/run/app"))
    ok(inetAddress, StringValue("10.0.0.1"), InetAddress.getByName("10.0.0.1"))
    ok(inetAddress, StringValue("::1"), InetAddress.getByName("::1"))
    bad(inetAddress, StringValue("example.com"))
    // Not literals: each would reach the JDK's name lookup if passed through.
    Vector("998.1.1.7", "1.2.3.256", "01.2.3.4", "1.2.3", "1.2.3.4.5", "fe80::1%eth0").foreach(
      text => bad(inetAddress, StringValue(text))
    )
    ok(inetAddress, StringValue("0.0.0.0"), InetAddress.getByName("0.0.0.0"))
  }

  test("time: ISO values and reader-chosen formats") {
    ok(isoInstant, StringValue("2024-02-29T03:30:00Z"), Instant.parse("2024-02-29T03:30:00Z"))
    ok(isoLocalDateTime, StringValue("2024-02-29T12:30"), LocalDateTime.of(2024, 2, 29, 12, 30))
    ok(isoLocalTime, StringValue("12:30"), LocalTime.of(12, 30))
    ok(
      localTime(DateTimeFormatter.ofPattern("HH.mm")),
      StringValue("07.15"),
      LocalTime.of(7, 15)
    )
    bad(isoLocalTime, StringValue("7pm"))
    ok(zoneId, StringValue("Asia/Seoul"), ZoneId.of("Asia/Seoul"))
    bad(zoneId, StringValue("Mars/Base"))
    ok(javaDuration, StringValue("PT1H30M"), Duration.ofMinutes(90))
    ok(finiteDuration, StringValue("90 seconds"), 90.seconds)
    bad(finiteDuration, StringValue("Inf"))
  }

  test("collections: lists, sequences and non-empty vectors") {
    val array = ArrayValue(Vector(NumberValue(BigDecimal(1)), NumberValue(BigDecimal(2))))
    ok(list(int), array, List(1, 2))
    val sequence: Decoder[Seq[Int]] = vector(int)
    ok(sequence, array, Seq(1, 2))
    ok(nonEmptyVector(int), array, Vector(1, 2))
    assertEquals(
      nonEmptyVector(int).decode(ArrayValue(Vector.empty)),
      Left(DecodeError.Invalid("array is empty"))
    )
  }

}
