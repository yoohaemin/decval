/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import scala.collection.immutable.VectorMap

import munit.FunSuite

final class RenderSuite extends FunSuite {

  object rich extends JsonModel with Bytes

  import rich.*

  test("every value case renders for an operator, not as a case class") {
    assertEquals(StringValue("a \"b\"\n").render, "\"a \\\"b\\\"\\u000a\"")
    assertEquals(NumberValue(BigDecimal("9090")).render, "9090")
    assertEquals(NumberValue(BigDecimal("1.50")).render, "1.5")
    assertEquals(NumberValue(BigDecimal("1e400")).render, "1E+400")
    assertEquals(BooleanValue(false).render, "false")
    assertEquals(NullValue.render, "null")
    assertEquals(
      ObjectValue(
        VectorMap("host" -> StringValue("db"), "ports" -> ArrayValue(Vector(NumberValue(1))))
      ).render,
      "{\"host\": \"db\", \"ports\": [1]}"
    )
  }

  test("bytes render as a length, so a recorded secret never shows its content") {
    val secret = BytesValue(Vector[Byte](1, 2, 3))
    assertEquals(secret.render, "<3 bytes>")
    assertEquals(Recorded(secret).render, "<3 bytes>")
  }

  test("every control character is escaped, and keys cannot fake an object's structure") {
    assertEquals(StringValue("a\u007fb\u0085c\\").render, "\"a\\u007fb\\u0085c\\\\\"")
    val forged =
      ObjectValue(VectorMap("host\": \"db\", \"port" -> NumberValue(1), "x\ny" -> NullValue))
    assertEquals(forged.render, "{\"host\\\": \\\"db\\\", \\\"port\": 1, \"x\\u000ay\": null}")
  }

  test("Unicode line and paragraph separators cannot break rendered values or object keys") {
    val separators = "\u2028\u2029"
    assertEquals(StringValue(separators).render, "\"\\u2028\\u2029\"")
    assertEquals(
      ObjectValue(VectorMap(separators -> NullValue)).render,
      "{\"\\u2028\\u2029\": null}"
    )
  }

}
