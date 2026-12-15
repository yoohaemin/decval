/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.util.Base64

import munit.FunSuite

final class BytesSuite extends FunSuite {

  object secrets extends FlatModel with Bytes

  object document extends JsonModel with Bytes

  private val raw: Array[Byte] = Array[Byte](0, 1, 2, 127, -128)

  private val base64 = Base64.getEncoder.encodeToString(raw)

  test("separate byte values compare and hash by content") {
    import document.*
    val first  = fromText(base64, BytesType).toOption.get
    val second = fromText(base64, BytesType).toOption.get
    assertEquals(first, second)
    assertEquals(first.hashCode, second.hashCode)
    assertEquals(Set(first, second).size, 1)
    assertEquals(Map(first -> "stored").get(second), Some("stored"))
  }

  test("mutating a source buffer cannot change loaded or recorded bytes") {
    import document.*
    val input  = raw.clone()
    val value  = BytesValue(input.toVector)
    val native = source[Resolved]("native")(_ => Right(Map("key" -> SourceValue(value))))
    val loaded = native("key").load(bytes).run((source, key) => source.lookup(key))
    input(0) = 42
    loaded match {
      case LoadResult.Found(decoded, resolution) =>
        assertEquals(decoded, raw.toVector)
        assertEquals(resolution.value.flatMap(recorded), Some(BytesValue(raw.toVector)))
      case other => fail(s"unexpected $other")
    }
  }

  test("a flat model reads bytes from base64 text, and rejects text that is not base64") {
    import secrets.*
    assertEquals(fromText(base64, BytesType).map(_.toString), Right("BytesValue(5 bytes)"))
    assertEquals(
      fromText(base64, BytesType).flatMap(byteArray.decode).map(_.toVector),
      Right(raw.toVector)
    )
    assertEquals(
      fromText("not base64!", BytesType),
      Left(DecodeError.Invalid("text is not valid base64"))
    )
  }

  test("a source hands bytes over natively, and the recorded value never shows its content") {
    import document.*
    val env =
      source[Resolved]("vault")(_ => Right(Map("key" -> SourceValue(BytesValue(raw.toVector)))))
    env("key").sensitive.load(bytes).run((source, key) => source.lookup(key)) match {
      case LoadResult.Found(value, resolution) =>
        assertEquals(value.toVector, raw.toVector)
        assertEquals(resolution.value.map(_.toString), Some("Recorded(<hidden>)"))
        assert(!resolution.toString.contains("127"))
      case other => fail(s"unexpected $other")
    }
    assertEquals(
      byteArray.decode(StringValue(base64)),
      Left(DecodeError.Expected("bytes", "string"))
    )
  }

  test("a mutable copy does not alter the recorded bytes") {
    import document.*
    val value = BytesValue(raw.toVector)
    val copy  = byteArray.decode(value).toOption.get
    copy(0) = 42
    assertEquals(value.value(0), 0.toByte)
  }

}
