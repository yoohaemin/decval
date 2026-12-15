/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import TestModel.*

import munit.FunSuite

final class LoadPlanSuite extends FunSuite {

  import EvalAccess.given

  type Eval[A] = EvalAccess.Effect[A]

  test(
    "map and validate run lazily, in the order written, and validate sees transformed values"
  ) {
    var calls = Vector.empty[String]
    val plan  = LoadPlan.independent[Eval, String, Int](() => Right(1))
    val checked: LoadPlan[Eval, String | Int, Int] = plan.map { value =>
      calls :+= s"map $value"; value + 1
    }
      .validate[Int] { loaded => calls :+= s"validate ${loaded.value}"; Vector.empty }
      .map { value => calls :+= s"map $value"; value * 2 }
    assertEquals(calls, Vector.empty)
    assertEquals(checked.direct()(), Right(Loaded(4, Vector.empty)))
    assertEquals(calls, Vector("map 1", "validate 2", "map 2"))
  }

  test("validation preserves original failures and short-circuits after rejection") {
    val errors    = Vector("original error")
    val failed    = LoadPlan.independent[Eval, String, Int](() => Left(errors))
    var calls     = 0
    val untouched = failed.validate[Int] { _ => calls += 1; Vector.empty }.map { value =>
      calls += 1; value
    }
    assertEquals(untouched.direct()(), Left(errors))
    assertEquals(calls, 0)
    val rejected = LoadPlan
      .independent[Eval, String, Int](() => Right(1))
      .validate[Int](_ => Vector(42))
      .map { value => calls += 1; value }
    assertEquals(rejected.direct()(), Left(Vector(42)))
    assertEquals(calls, 0)
  }

  test("a validator cannot change the load, and a transformation keeps the original provenance") {
    val plan   = LoadPlan.of[Shape](new Shape[Load[Eval, String]] { def value = loader })
    val loaded = plan.direct()().toOption.get
    val projected: LoadPlan[Eval, String | Missing, Int]  = plan.map(_.value + 1)
    val widened: LoadPlan[Eval, String | Missing, AnyVal] = projected
    val cleaned                                           = projected.direct()()
    assertEquals(cleaned.map(_.value), Right(2))
    assertEquals(widened.direct()(), cleaned)
    assertEquals(projected.declarations, plan.declarations)
    assertEquals(projected.dependencies, plan.dependencies)
    assertEquals(View.of(projected).load(), 2)
    assertEquals(cleaned.map(_.resolutions), Right(loaded.resolutions))
    val replaced = compileErrors("plan.validate[String](loaded => Right(loaded))")
    assert(replaced.contains("Found:"), replaced)
  }

  trait Shape[F[+_]] { def value: F[Int] }

  private def loader: Loader[Eval, String, Int, Boolean] =
    EvalAccess.fixedLoader(TestSources.declaration.hardcoded(NumberType, sensitive = false))(
      LoadResult.Found(1, TestSources.resolution.Hardcoded)
    )

  test("plans preserve the precise error type of the blueprint") {
    val blueprint = new Shape[Load[Eval, String]] {
      def value: Loader[Eval, String, Int, Boolean] = loader
    }
    val plan: LoadPlan[Eval, String | Missing, Shape[Resolved]] = LoadPlan.of[Shape](blueprint)
    assertEquals(plan.direct()().toOption.get.value.value, 1)
    assertEquals(plan.dependencies, Vector.empty)
  }

  test("plans retain heterogeneous error unions and accumulate failures") {
    final case class OtherError(code: Int)
    trait Pair[F[+_]] extends Shape[F] { def other: F[String] }
    def failed[A, E](error: E): Loader[Eval, E, A, Boolean] =
      EvalAccess.fixedLoader()(LoadResult.Failed(error))
    val blueprint = new Pair[Load[Eval, String | OtherError]] {
      def value: Loader[Eval, String, Int, Boolean]        = failed("invalid")
      def other: Loader[Eval, OtherError, String, Boolean] = failed(OtherError(2))
    }
    val plan: LoadPlan[Eval, String | OtherError | Missing, Pair[Resolved]] =
      LoadPlan.of[Pair](blueprint)
    assertEquals(plan.direct()(), Left(Vector("invalid", OtherError(2))))
  }

}
