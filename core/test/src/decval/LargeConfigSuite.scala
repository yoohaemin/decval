/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import TestModel.*

import munit.FunSuite

import decval.LargeConfig.*

final class LargeConfigSuite extends FunSuite {

  import EvalAccess.given

  type Eval[A] = EvalAccess.Effect[A]

  private def constant(value: Int): Loader[Eval, Nothing, Int, Boolean] =
    EvalAccess.fixedLoader(TestSources.declaration.hardcoded(NumberType, sensitive = false))(
      LoadResult.Found(value, TestSources.resolution.Hardcoded)
    )

  test("loads 420 fields aggregated across inherited traits") {
    val result =
      LoadPlan.of[AllConfig](new Blueprint[Eval, Nothing]((_, index) => constant(index))).direct()()
    val loaded = result.toOption.get.value
    assertEquals(loaded.value0, 0)
    assertEquals(loaded.value209, 209)
    assertEquals(loaded.value419, 419)
    assertEquals(result.toOption.get.resolutions.size, FieldCount)
  }

}
