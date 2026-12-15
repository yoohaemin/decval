/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import decval.TestModel.*
import zio.*
import munit.FunSuite

final class InterpreterSuite extends FunSuite {

  private val engine = ZQueryAccess

  import engine.given

  private def run[E, A](effect: ZIO[Any, E, A]): A =
    Unsafe.unsafe(implicit unsafe => Runtime.default.unsafe.run(effect).getOrThrowFiberFailure())

  test("zipWith batches both inputs in one request and keeps the left metadata") {
    val (loaded, batches) = run(for {
      reads <- Ref.make(Vector.empty[Vector[String]])
      data  <- engine.source(TestModel)("settings")(keys =>
        reads
          .update(_ :+ keys)
          .as(
            Map(
              "host" -> SourceValue(StringValue("example"), Map("region" -> "east"), Some("1")),
              "port" -> SourceValue(NumberValue(80))
            )
          )
      )
      blueprint = new Port[engine.Loader] {
        def port = data("host").sensitive
          .load(string)
          .zipWith(data("port").load(int))((host, port) => host.length + port)
      }
      result <- LoadPlan.of[Port](blueprint).direct().run
      calls  <- reads.get
    } yield (result.toOption.get, calls))
    assertEquals(batches, Vector(Vector("host", "port")))
    assertEquals(loaded.value.port, 87)
    val field = loaded.resolutions.head
    assertEquals(field.declaration.sources.map(_.source.key), Vector("host", "port"))
    assertEquals(
      field.resolution,
      Resolution(field.declaration.sources.head.source, None, Map("region" -> "east"), Some("1"))
    )
    assertEquals(Inspection.safe(loaded).head.value, InspectedValue.Redacted)
    assertEquals(Inspection.safe(loaded, Set("port")).head.value, InspectedValue.Unavailable)
  }

  test("direct loads batch and deduplicate while equal display labels remain independent") {
    trait Fields[F[+_]] { def a: F[Int]; def b: F[Int]; def c: F[Int] }
    val result = run {
      for {
        reads <- Ref.make(Vector.empty[Vector[String]])
        first <- engine.source(TestModel)("same")(keys =>
          reads.update(_ :+ keys) *>
            ZIO.succeed(Map("key" -> SourceValue(NumberValue(1))))
        )
        second <- engine.source(TestModel)("same")(_ =>
          ZIO.succeed(Map("key" -> SourceValue(NumberValue(2))))
        )
        blueprint = new Fields[Load[engine.Query, FieldLoadError]] {
          def a: Loader[engine.Query, FieldLoadError, Int, Boolean] = first("key").load(int)
          def b: Loader[engine.Query, FieldLoadError, Int, Boolean] = first("key").load(int)
          def c: Loader[engine.Query, FieldLoadError, Int, Boolean] = second("key").load(int)
        }
        loaded <- _root_.decval.LoadPlan.of[Fields](blueprint).direct().run
        calls  <- reads.get
      } yield (loaded.toOption.get.value, calls)
    }
    assertEquals((result._1.a, result._1.b, result._1.c), (1, 1, 2))
    assertEquals(result._2, Vector(Vector("key")))
  }

  trait Port[F[+_]] { def port: F[Int] }

  test("a view runs the plan as ZQuery on every load, binding the blueprint once") {
    var blueprints = 0
    var loaders    = 0
    val result     = run {
      for {
        port     <- Ref.make(5)
        physical <- engine.source(TestModel)("constant")(_ =>
          port.get.map(value => Map("port" -> SourceValue(NumberValue(value))))
        )
        view = View.of(_root_.decval.LoadPlan.of[Port] {
          blueprints += 1
          new Port[Load[engine.Query, FieldLoadError]] {
            def port: Loader[engine.Query, FieldLoadError, Int, Boolean] = {
              loaders += 1
              physical("port").load(int)
            }
          }
        })
        first  <- view.load
        _      <- port.set(6)
        second <- view.load
      } yield (first.port, second.port)
    }
    assertEquals(result, (5, 6))
    assertEquals((blueprints, loaders), (1, 1))
  }

  test("null values, optional codecs and source provenance load through ZQuery") {
    trait Nullable[F[+_]] { def value: F[Option[String]] }
    val db = run(
      engine.source(TestModel)("database")(_ =>
        ZIO.succeed(Map("key" -> SourceValue(NullValue, Map("revision" -> "42"), Some("42"))))
      )
    )
    // optionalIfMissing does not coerce a present null for a required String decoder.
    val strict =
      _root_.decval.LoadPlan.of[Nullable](new Nullable[Load[engine.Query, FieldLoadError]] {
        def value: Loader[engine.Query, FieldLoadError, Option[String], Boolean] =
          db("key").sensitive.load(string).optionalIfMissing
      })
    assert(run(strict.direct().run).isLeft)
    val nullable =
      _root_.decval.LoadPlan.of[Nullable](new Nullable[Load[engine.Query, FieldLoadError]] {
        def value: Loader[engine.Query, FieldLoadError, Option[String], Boolean] =
          db("key").sensitive.load(option(string))
      })
    val loaded = run(nullable.direct().run).toOption.get
    assertEquals(loaded.value.value, None)
    assertEquals(
      loaded.resolutions.head.resolution,
      Resolution(
        SourceKey(db, "key"),
        Some(Recorded(NullValue)),
        Map("revision" -> "42"),
        Some("42")
      )
    )
    assertEquals(Inspection.safe(loaded).head.value, InspectedValue.Redacted)
  }

  test("an undeclared key fails the view's load without a live read") {
    val undeclared =
      run(
        engine.source(TestModel)("undeclared")(_ => ZIO.dieMessage("live reads must not execute"))
      )
    val loader = new Loader[engine.Query, Nothing, Int, Boolean] {
      val declarations                                                      = Vector.empty
      val dependencies                                                      = Vector.empty
      def run(read: SourceReader[engine.Query])(using Access[engine.Query]) =
        read(undeclared, "key").map(_ => LoadResult.NotFound(SourceKey(undeclared, "key")))
    }
    val view =
      View.of(_root_.decval.LoadPlan.of[Port](new Port[Load[engine.Query, FieldLoadError]] {
        def port: Loader[engine.Query, Nothing, Int, Boolean] = loader
      }))
    val exit = run(view.load.exit)
    assert(exit.causeOption.exists(_.defects.exists(_.isInstanceOf[InvalidLoadPlan])), exit)
  }

}
