/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite

final class NativeValuesSuite extends FunSuite {

  import nativeModel.*

  trait Rates[F[+_]] { def rates: F[Map[String, BigDecimal]] }

  private val rates = cell[Map[String, BigDecimal]]("rates")

  private def planOf(source: Source[Resolved]) =
    LoadPlan.of[Rates](new Rates[Load[Resolved, FieldLoadError]] {
      def rates = NativeValuesSuite.this.rates.load(source)
    })

  test("a cell serves its value under its label and renders only the kind") {
    val source = rates.source[Resolved](Right(Map("JPY" -> BigDecimal(150))))
    val loaded = planOf(source).direct().toOption.get
    assertEquals(loaded.value.rates, Map("JPY" -> BigDecimal(150)))
    assertEquals(Inspection.safe(loaded).map(_.value.render), Vector("<rates>"))
  }

  test("a failed read makes the field unavailable") {
    val failure = new RuntimeException("down")
    val source  = rates.source[Resolved](Left(failure))
    assertEquals(
      planOf(source).direct().map(_.value),
      Left(Vector(FieldLoadError.Unavailable(SourceKey(source, "rates"), LoadCause(failure))))
    )
  }

  test("a kind decodes only its own values, even under the same name") {
    val other = cell[Map[String, BigDecimal]]("rates")
    assertEquals(
      native(rates.kind).decode(NativeValue(other.kind, Map.empty)),
      Left(DecodeError.Expected("rates", "rates"))
    )
  }

}
