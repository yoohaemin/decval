/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.examples

import cats.effect.unsafe.implicits.global
import decval.*
import munit.FunSuite
import tutorials.*

/**
 * Exercise the actual Scala fences compiled by examples.test.generatedSources.
 */
final class CookbookSuite extends FunSuite {

  test("each batching adapter sends both distinct keys in a single request") {
    val batch = Right(("N", "S", "N", Vector(Vector("north", "south"))))
    assertEquals(
      Support.unsafeRun(cookbook_zquery.program.zip(cookbook_zquery.program)),
      (batch, batch)
    )
    val fetch = cookbook_fetch.program
    assertEquals(fetch.product(fetch).unsafeRunSync(), (batch, batch))
  }

  test("plain, effectful and service reads") {
    assertEquals(concepts_access.result, Right("Radar"))
    assertEquals(cookbook_cats.program.unsafeRunSync(), Right("Departures"))
    assertEquals(Support.unsafeRun(cookbook_services.program), "Arrivals")
    assertEquals(Support.unsafeRun(cookbook_zio.currentPort), Right(9090))
  }

  test("the representation determines which digits survive parsing") {
    assertEquals(cookbook_double_json.exact, Right(BigDecimal("9007199254740993")))
    assertEquals(cookbook_double_json.rounded, Right(BigDecimal("9007199254740992")))
  }

  test("custom models and text decoders") {
    assertEquals(cookbook_device.decoded, Right(Vector[Byte](10, 20)))
    assertEquals(cookbook_coordinates.decoded, Right(cookbook_coordinates.location))
    assertEquals(cookbook_shared.low, Right(4))
    assertEquals(cookbook_shared.high, Left(DecodeError.Invalid("Zoom must be between 0 and 22")))
    assertEquals(cookbook_text.example, Right(cookbook_text.Route("HND", "NRT")))
    assertEquals(
      cookbook_text.route("HND/"),
      Left(DecodeError.Invalid("Expected two airports separated by /"))
    )
  }

  test("read raw and typed inputs") {
    assertEquals(cookbook_json.result, Right("ja"))
    assertEquals(cookbook_product.result, Right(cookbook_product.Stop("NRT", Some(4))))
    assertEquals(cookbook_product.pending, Right(cookbook_product.Stop("NRT", None)))
    assertEquals(cookbook_mixed.result, Right(7))
    assertEquals(cookbook_combine.result, Right(cookbook_combine.Endpoint("api.example", 443)))
    assertEquals(cookbook_native.result, Right(64))
    assertEquals(cookbook_testing.result, Right("Ueno"))
  }

  test("select the requested shape before reading") {
    assertEquals(cookbook_partial.fields, Vector("destination"))
    assertEquals(cookbook_partial.city, Right("Osaka"))
    assertEquals(cookbook_partial.printJob, Left(Vector(Missing("tray"))))
  }

  test("distinguish missing, null and invalid values") {
    import cookbook_optional.*
    assertEquals(absent, Right(None))
    assertEquals(hidden, Right(Some(None)))
    assertEquals(read("""{"caption":"Arrivals"}"""), Right(Some(Some("Arrivals"))))
    invalid match {
      case Left(
            Vector(
              FieldLoadError.Decode(SourceKey(ref, "caption"), DecodeError.Expected(_, "number"))
            )
          ) =>
        assertEquals(ref.label, "Display")
      case other => fail(s"Unexpected caption result: $other")
    }
  }

  test("report only the intended fields and errors") {
    assertEquals(
      cookbook_errors.problems,
      Left(
        "LoadErrors(name: missing, count: decode failure at Sample[count] (expected number, text is not a valid number))"
      )
    )
    assertEquals(cookbook_related.result, Left(Vector("First departure must precede the last")))
    assertEquals(cookbook_redaction.report, Right(Vector(("note", "Dispatch", "<redacted>"))))
  }

  test("keep a complete pair after an incomplete refresh") {
    assertEquals(
      Support.unsafeRun(cookbook_consistent.program),
      (false, Right(("A", "Kyoto")), Right(("B", "Osaka")))
    )
  }

  test("a rejected proposal leaves no history") {
    val (edit, history) = Support.unsafeRun(cookbook_edits.program)
    assertEquals(
      edit,
      Left(ManagementError.InvalidValue("rows", DecodeError.Expected("number", "string")))
    )
    assertEquals(history, Right(Vector.empty))
  }

}
