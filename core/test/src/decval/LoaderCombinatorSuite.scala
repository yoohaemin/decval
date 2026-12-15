/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite

/**
 * Constants and loader combinators.
 */
final class LoaderCombinatorSuite extends FunSuite {

  object file extends JsonModel

  final case class Credentials(user: String, password: String)

  trait Client[F[+_]] { def credentials: F[Option[Credentials]] }

  private def sourceOf(values: Map[String, file.Value]) =
    file.source[Resolved]("file")(keys =>
      Right(keys.flatMap(key => values.get(key).map(key -> SourceValue(_))).toMap)
    )

  private val down = file.source[Resolved]("down")(_ => Left(new RuntimeException("unreachable")))

  private def planOf(source: file.Source[Resolved]) =
    LoadPlan.of[Client](new Client[Load[Resolved, FieldLoadError]] {
      def credentials =
        Loader.allOrNone(
          source("client.user").load(file.string),
          source("client.password").sensitive.load(file.string)
        )(Credentials.apply)
    })

  private def run[A](loader: Loader[Resolved, FieldLoadError, A, Boolean]) =
    loader.run((source, key) => source.lookup(key))

  trait Listener[F[+_]] { def port: F[Int] }

  test("a constant has no read dependencies, failure or missing case") {
    val fixed = Loader.constant[Resolved, Int](label = "Default", value = 8080)
    class Fixed extends Listener[DirectAccess.Loader] {
      def port: Loader[Resolved, Nothing, Int, false] = fixed
    }
    val plan: LoadPlan[Resolved, Nothing, Listener[Resolved]] =
      LoadPlan.of[Listener](new Fixed)
    assertEquals(plan.dependencies, Vector.empty)
    val location = fixed.declarations.head.source
    assertEquals(location.ref.label, "Default")
    assertEquals(location.key, "Default")
    assertEquals(
      fixed.run((_, _) => fail("unexpected read")),
      LoadResult.Found(8080, Resolution(location, None, Map.empty, None))
    )
    val loaded = plan.direct().toOption.get
    assertEquals(loaded.value.port, 8080)
    assertEquals(
      Inspection.safe(loaded),
      Vector(InspectedField("port", location, InspectedValue.Unavailable))
    )
  }

  test("a constant fallback removes Missing but preserves decode and source errors") {
    class Blueprint(source: file.Source[Resolved]) extends Listener[DirectAccess.Loader] {
      def port: Loader[Resolved, FieldLoadError, Int, false] =
        source("port")
          .load(file.int)
          .orElse[Int, Nothing, false](Loader.constant(label = "Default", value = 8080))
    }
    def plan(
      source: file.Source[Resolved]
    ): LoadPlan[Resolved, FieldLoadError, Listener[Resolved]] =
      LoadPlan.of[Listener](new Blueprint(source))
    val empty    = sourceOf(Map.empty)
    val fallback = plan(empty)
    assertEquals(fallback.dependencies, Vector(SourceKey(empty, "port")))
    assertEquals(
      fallback.declarations.head.sources.map(_.source.ref.label),
      Vector("file", "Default")
    )
    assertEquals(fallback.direct().map(_.value.port), Right(8080))
    val configured = sourceOf(Map("port" -> file.NumberValue(9000)))
    assertEquals(plan(configured).direct().map(_.value.port), Right(9000))
    val bad = sourceOf(Map("port" -> file.StringValue("invalid")))
    assertEquals(
      plan(bad).direct().left.toOption.get,
      Vector(
        FieldLoadError.Decode(SourceKey(bad, "port"), DecodeError.Expected("number", "string"))
      )
    )
    val cause       = new RuntimeException("down")
    val unavailable = file.source[Resolved]("offline")(_ => Left(cause))
    assertEquals(
      plan(unavailable).direct().left.toOption.get,
      Vector(FieldLoadError.Unavailable(SourceKey(unavailable, "port"), LoadCause(cause)))
    )
  }

  test("a constant in an effectful blueprint reuses the supplied object without rendering it") {
    import EvalAccess.given
    val input = new Object { override def toString = fail("rendered input") }
    trait Shape[F[+_]] { def data: F[Object] }
    val plan = LoadPlan.of[Shape](new Shape[EvalAccess.Loader] {
      def data = Loader.constant(label = "Bundled", value = input)
    })
    val read   = plan.direct()
    val loaded = read().toOption.get
    assert(loaded.value.data eq input)
    assert(read().toOption.get.value.data eq input)
    assertEquals(Inspection.safe(loaded).head.value.render, "<unavailable>")
  }

  test("missingIfNone reverses optionalIfMissing without changing reads or provenance") {
    val input = sourceOf(Map("port" -> file.NumberValue(80), "bad" -> file.StringValue("oops")))
    for (key <- Vector("port", "missing", "bad")) {
      val original                                              = input(key).load(file.int)
      val restored: Loader[Resolved, FieldLoadError, Int, true] =
        original.optionalIfMissing.missingIfNone
      assertEquals(restored.declarations, original.declarations)
      assertEquals(restored.dependencies, original.dependencies)
      assertEquals(run(restored), run(original))
    }
  }

  test("missingIfNone treats decoded None as missing and preserves the last attempted key") {
    val input = sourceOf(Map("empty" -> file.NullValue))
    val empty = input("empty").load(file.option(file.int)).missingIfNone
    assertEquals(run(empty), LoadResult.NotFound(SourceKey(input, "empty")))
    val fallback = Loader.constant[Resolved, Int]("default", 80)
    assertEquals(run(empty.orElse(fallback)), run(fallback))
    val missing =
      input("a").load(file.option(file.int)).orElse(input("b").load(file.option(file.int)))
    assertEquals(run(missing.missingIfNone), LoadResult.NotFound(SourceKey(input, "b")))
    val cause   = new RuntimeException("offline")
    val offline = file.source[Resolved]("offline")(_ => Left(cause))
    val failed  = offline("port").load(file.option(file.int))
    assertEquals(
      run(failed.missingIfNone.orElse(fallback)),
      LoadResult.Failed(FieldLoadError.Unavailable(SourceKey(offline, "port"), LoadCause(cause)))
    )
  }

  test("missingIfNone requires an optional payload") {
    val errors = compileErrors("""Loader.constant[Resolved, Int]("fixed", 1).missingIfNone""")
    assert(errors.contains("missingIfNone"), errors)
  }

  test("zipWith evaluates both inputs and prefers the first failure, then the first absence") {
    val source = sourceOf(
      Map(
        "a"    -> file.NumberValue(2),
        "b"    -> file.NumberValue(3),
        "badA" -> file.StringValue("a"),
        "badB" -> file.StringValue("b")
      )
    )
    def key(name: String) = SourceKey(source, name)
    def bad(name: String) = LoadResult.Failed(
      FieldLoadError.Decode(key(name), DecodeError.Expected("number", "string"))
    )
    val cases = Vector(
      ("a", "b", LoadResult.Found(5, Resolution(key("a"), None, Map.empty, None))),
      ("a", "y", LoadResult.NotFound(key("y"))),
      ("x", "b", LoadResult.NotFound(key("x"))),
      ("x", "y", LoadResult.NotFound(key("x"))),
      ("a", "badB", bad("badB")),
      ("badA", "b", bad("badA")),
      ("x", "badB", bad("badB")),
      ("badA", "y", bad("badA")),
      ("badA", "badB", bad("badA"))
    )
    cases.foreach { (left, right, expected) =>
      var calls  = 0
      var reads  = Vector.empty[String]
      val loader = source(left).load(file.int).zipWith(source(right).load(file.int)) { (a, b) =>
        calls += 1
        a + b
      }
      val actual = loader.run { (s, k) =>
        reads :+= k
        s.lookup(k)
      }
      assertEquals(actual, expected)
      assertEquals(reads, Vector(left, right))
      assertEquals(calls, if (left == "a" && right == "b") 1 else 0)
    }
  }

  test("zipWith preserves distinct error types and the missing flags") {
    import EvalAccess.given
    val left  = EvalAccess.fixedLoader[Int, String]()(LoadResult.Failed("left"))
    val right = EvalAccess.fixedLoader[String, Int]()(LoadResult.Failed(2))
    val zipped: Loader[EvalAccess.Effect, String | Int, String, Boolean] =
      left.zipWith(right)((a, b) => b + a)
    assertEquals(zipped.run((_, _) => fail("unexpected read"))(), LoadResult.Failed("left"))
    val fixed                                        = Loader.constant[Resolved, Int]("fixed", 1)
    val total: Loader[Resolved, Nothing, Int, false] = fixed.zipWith(fixed)(_ + _)
    val missing                                      = sourceOf(Map.empty)("missing").load(file.int)
    val a: Loader[Resolved, FieldLoadError, Int, true] = missing.zipWith(fixed)(_ + _)
    val b: Loader[Resolved, FieldLoadError, Int, true] = fixed.zipWith(missing)(_ + _)
    assertEquals(run(total), run(fixed.map(_ * 2)))
    assertEquals(run(a), run(missing))
    assertEquals(run(b), run(missing))
  }

  test("partial allOrNone identifies the actual missing location and permits fallback") {
    val source          = sourceOf(Map("a" -> file.NumberValue(1), "c" -> file.NumberValue(3)))
    def at(key: String) = source(key).load(file.int)
    val missing         = LoadResult.NotFound(SourceKey(source, "b"))
    val pair            = Loader.allOrNone(at("a"), at("b"))(_ + _)
    assertEquals(run(pair), missing)
    val triple = Loader.allOrNone(at("a"), at("b"), at("c"))(_ + _ + _)
    assertEquals(run(triple), missing)
    val fallback = Loader.constant[Resolved, Option[Int]]("default", Some(42))
    assertEquals(run(triple.orElse(fallback)), run(fallback))
  }

  test(
    "three-input allOrNone combines only a complete group and prioritizes failure over absence"
  ) {
    val source = sourceOf(
      Map(
        "a"   -> file.NumberValue(1),
        "b"   -> file.NumberValue(2),
        "c"   -> file.NumberValue(3),
        "bad" -> file.StringValue("invalid")
      )
    )
    var calls                                  = 0
    def group(a: String, b: String, c: String) =
      Loader.allOrNone(
        source(a).load(file.int),
        source(b).load(file.int),
        source(c).load(file.int)
      ) { (x, y, z) =>
        calls += 1; 100 * x + 10 * y + z
      }
    assertEquals(
      run(group("x", "y", "z")),
      LoadResult.Found(None, Resolution(SourceKey(source, "x"), None, Map.empty, None))
    )
    assertEquals(
      run(group("x", "bad", "a")),
      LoadResult.Failed(
        FieldLoadError.Decode(SourceKey(source, "bad"), DecodeError.Expected("number", "string"))
      )
    )
    assertEquals(calls, 0)
    assertEquals(
      run(group("a", "b", "c")),
      LoadResult.Found(Some(123), Resolution(SourceKey(source, "a"), None, Map.empty, None))
    )
    assertEquals(calls, 1)
  }

  test("allOrNone combines every value when all are present") {
    val source = sourceOf(
      Map("client.user" -> file.StringValue("api"), "client.password" -> file.StringValue("s"))
    )
    val loaded = planOf(source).direct().toOption.get
    assertEquals(loaded.value.credentials, Some(Credentials("api", "s")))
    assertEquals(
      loaded.resolutions.map(_.resolution),
      Vector(Resolution(SourceKey(source, "client.user"), None, Map.empty, None))
    )
  }

  test("allOrNone is None when every value is absent") {
    assertEquals(planOf(sourceOf(Map.empty)).direct().map(_.value.credentials), Right(None))
  }

  test("allOrNone fails the plan as missing when only some values are present") {
    val source = sourceOf(Map("client.user" -> file.StringValue("api")))
    assertEquals(planOf(source).direct().map(_.value), Left(Vector(Missing("credentials"))))
  }

  test("allOrNone fails with a component's failure") {
    val source = sourceOf(
      Map("client.user" -> file.NumberValue(1), "client.password" -> file.StringValue("s"))
    )
    assertEquals(
      planOf(source).direct().map(_.value),
      Left(
        Vector(
          FieldLoadError.Decode(
            SourceKey(source, "client.user"),
            DecodeError.Expected("string", "number")
          )
        )
      )
    )
  }

  test("map transforms a found value and keeps its provenance") {
    val source = sourceOf(Map("port" -> file.NumberValue(80)))
    assertEquals(
      run(source("port").load(file.int).map(_ + 1)),
      LoadResult.Found(
        81,
        Resolution(
          SourceKey(source, "port"),
          Some(file.Recorded(file.NumberValue(80))),
          Map.empty,
          None
        )
      )
    )
  }

  test("optionalIfUnavailable is None while the source cannot be read") {
    assertEquals(
      run(down("port").load(file.int).optionalIfUnavailable),
      LoadResult.Found(None, Resolution(SourceKey(down, "port"), None, Map.empty, None))
    )
  }

  test("optionalIfUnavailable still fails on a malformed value and stays missing when absent") {
    val source = sourceOf(Map("port" -> file.StringValue("eighty")))
    assertEquals(
      run(source("port").load(file.int).optionalIfUnavailable),
      LoadResult.Failed(
        FieldLoadError.Decode(
          SourceKey(source, "port"),
          DecodeError.Expected("number", "string")
        )
      )
    )
    assertEquals(
      run(source("host").load(file.string).optionalIfUnavailable),
      LoadResult.NotFound(SourceKey(source, "host"))
    )
  }

}
