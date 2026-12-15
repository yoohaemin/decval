/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package outside

import munit.FunSuite
import zio.*

import decval.*
import ZIOAccess.Loader

trait Port[F[+_]] { def port: F[Int] }

trait Settings[F[+_]] extends Port[F] { def name: F[String] }

/**
 * The views macro and `validate` expand where an application calls them, outside the library's
 * packages.
 */
final class OutsideViewsSuite extends FunSuite {

  object file extends JsonModel

  test("a constant fallback infers the effect with the adapter loader alias imported") {
    val env       = ZIOAccess.source(file)("env")(_ => ZIO.succeed(Map.empty))
    val blueprint = new Port[Loader] {
      def port = env("port").load(file.int).orElse(Loader.constant(label = "Default", value = 8080))
    }
    val plan   = LoadPlan.of[Port](blueprint)
    val loaded = Unsafe.unsafe(implicit u =>
      Runtime.default.unsafe
        .run(plan.direct()(using ZIOAccess))
        .getOrThrowFiberFailure()
        .toOption
        .get
    )
    assertEquals(loaded.value.port, 8080)
    assertEquals(Inspection.safe(loaded).map(_.source.ref.label), Vector("Default"))
  }

  test("consumers cannot manufacture a views environment") {
    val errors = compileErrors("Views.of[Settings, String](Vector.empty)")
    assert(errors.contains("Expected a term, but found a type: Views"), errors)
  }

  test("views and their checks expand and run outside the library's packages") {
    val values = ZIOAccess.source(file)("values")(_ =>
      ZIO.succeed(
        Map(
          "port" -> SourceValue[file.Value](file.NumberValue(8080)),
          "name" -> SourceValue[file.Value](file.StringValue("api"))
        )
      )
    )
    val views = ZIOAccess
      .views[Settings](new Settings[Loader] {
        def port = values("port").load(file.int)
        def name = values("name").load(file.string)
      })
      .validate[Port](port => Vector("port is privileged").filter(_ => port.port < 1024))
    val port = Unsafe.unsafe(implicit unsafe =>
      Runtime.default.unsafe
        .run(views.environment.flatMap(_.get[View[UIO, Port[Resolved]]].load))
        .getOrThrowFiberFailure()
    )
    assertEquals(port.port, 8080)
  }

}
