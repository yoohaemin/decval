/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite
import zio.*

import decval.TestModel.*
import decval.LargeConfig.*

final class LargeInheritedConfigSuite extends FunSuite {

  private val engine = ZQueryAccess

  private type Query[A] = engine.Query[A]

  import engine.given

  private def run[E, A](effect: ZIO[Any, E, A]): A =
    Unsafe.unsafe(implicit unsafe => Runtime.default.unsafe.run(effect).getOrThrowFiberFailure())

  test("loads 420 fields from inherited traits, and narrowed plans read only their own") {
    val sourceValues =
      (0 until FieldCount).iterator
        .map(index => s"value$index" -> NumberValue(BigDecimal(index)))
        .toMap
    val source = run(
      engine.source(TestModel)("large-config")(_ =>
        ZIO.succeed(sourceValues.view.mapValues(SourceValue(_)).toMap)
      )
    )
    val plan = _root_.decval.LoadPlan
      .of[AllConfig](new Blueprint[Query, FieldLoadError]((key, _) => source(key).load(int)))
    val loaded = run(plan.direct().run).toOption.get

    assertEquals(plan.declarations.size, FieldCount)
    assertEquals(loaded.resolutions.size, FieldCount)
    assertEquals(loaded.resolutions.iterator.map(_.declaration.field).toSet.size, FieldCount)
    assertEquals(loaded.value.value0, 0)
    assertEquals(loaded.value.value59, 59)
    assertEquals(loaded.value.value180, 180)
    assertEquals(loaded.value.value419, 419)

    val blueprint = new Blueprint[Query, FieldLoadError]((key, _) => source(key).load(int))
    val first     = _root_.decval.LoadPlan.of[Consumer0](blueprint)
    val middle    = _root_.decval.LoadPlan.of[Consumer3](blueprint)
    val last      = _root_.decval.LoadPlan.of[Consumer6](blueprint)
    assertEquals(middle.dependencies.map(_.key), (180 until 240).map(i => s"value$i").toVector)
    val narrowed = run(View.of(first).load.zip(View.of(middle).load).zip(View.of(last).load))
    assertEquals(narrowed._1.value0, 0)
    assertEquals(narrowed._2.value180, 180)
    assertEquals(narrowed._3.value419, 419)
  }

}
