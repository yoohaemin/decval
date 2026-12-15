/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import cats.effect.{ IO, Ref }
import cats.effect.unsafe.implicits.global

import munit.FunSuite

import FetchAccess.given

final class FetchAccessSuite extends FunSuite {

  import TestModel.*

  test("a direct load reads each source once for all its keys, and a repeated key once") {
    trait Settings[F[+_]] { def a: F[Int]; def b: F[Int]; def again: F[Int]; def c: F[Int] }
    val program = for {
      calls <- Ref.of[IO, Vector[Vector[String]]](Vector.empty)
      values = Map("a" -> 1, "b" -> 2, "c" -> 3)
      first  = FetchAccess.source(TestModel)("first")(keys =>
        calls
          .update(_ :+ keys.sorted)
          .as(
            keys
              .flatMap(key =>
                values.get(key).map(v => key -> SourceValue(NumberValue(BigDecimal(v))))
              )
              .toMap
          )
      )
      second = FetchAccess.source(TestModel)("second")(keys =>
        calls
          .update(_ :+ keys.sorted)
          .as(
            keys
              .flatMap(key =>
                values.get(key).map(v => key -> SourceValue(NumberValue(BigDecimal(v))))
              )
              .toMap
          )
      )
      plan = LoadPlan.of[Settings](new Settings[FetchAccess.Loader] {
        def a     = first("a").load(int)
        def b     = first("b").load(int)
        def again = first("a").load(int)
        def c     = second("c").load(int)
      })
      loaded <- summon[QueryRunner[IO, FetchAccess.Query]].run(plan.direct())
      seen   <- calls.get
    } yield (loaded.map(l => (l.value.a, l.value.b, l.value.again, l.value.c)), seen)
    val (loaded, seen) = program.unsafeRunSync()
    assertEquals(loaded, Right((1, 2, 1, 3)))
    assertEquals(seen.sortBy(_.head), Vector(Vector("a", "b"), Vector("c")))
  }

  test("independent adapters isolate equal labels and keys in the same batch") {
    trait Pair[F[+_]] { def left: F[Int]; def right: F[Int] }
    val first = FetchAccess.source(TestModel)("same")(_ =>
      IO.pure(Map("key" -> SourceValue(NumberValue(11))))
    )
    val second = new FetchAccess[IO].source(TestModel)("same")(_ =>
      IO.pure(Map("key" -> SourceValue(NumberValue(22))))
    )
    val plan = LoadPlan.of[Pair](new Pair[FetchAccess.Loader] {
      def left  = first("key").load(int)
      def right = second("key").load(int)
    })
    val loaded = FetchAccess.run(plan.direct()).unsafeRunSync()
    assertEquals(loaded.map(l => (l.value.left, l.value.right)), Right((11, 22)))
  }

  test("a raised read is Unavailable for every key in its batch") {
    trait Pair[F[+_]] { def a: F[Int]; def b: F[Int] }
    val down =
      FetchAccess.source(TestModel)("down")(_ => IO.raiseError(new IllegalStateException("x")))
    val plan = LoadPlan.of[Pair](new Pair[FetchAccess.Loader] {
      def a = down("a").load(int)
      def b = down("b").load(int)
    })
    val result = summon[QueryRunner[IO, FetchAccess.Query]].run(plan.direct()).unsafeRunSync()
    assert(result.left.exists(_.forall(_.isInstanceOf[FieldLoadError.Unavailable])), result)
  }

}
