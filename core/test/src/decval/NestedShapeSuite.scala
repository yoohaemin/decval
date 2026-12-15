/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite

import TestModel.*

final class NestedShapeSuite extends FunSuite {

  import EvalAccess.given

  type IO[A] = EvalAccess.Effect[A]

  trait Endpoint[F[+_]] { def host: F[String]; def port: F[Int] }

  trait Tls[F[+_]] { def enabled: F[Boolean] }

  trait Server[F[+_]] extends Endpoint[F] { def tls: Tls[F] }

  // `server` and `db` both have `host` and `port`: nesting is what keeps them apart.
  trait App[F[+_]] { def name: F[String]; def server: Server[F]; def db: Endpoint[F] }

  private val values: Map[String, SourceValue[Value]] = Map(
    "name"               -> SourceValue(StringValue("app")),
    "server.host"        -> SourceValue(StringValue("api.internal")),
    "server.port"        -> SourceValue(NumberValue(8080)),
    "server.tls.enabled" -> SourceValue(BooleanValue(true)),
    "db.host"            -> SourceValue(StringValue("db.internal")),
    "db.port"            -> SourceValue(NumberValue(5432))
  )

  private def source(values: Map[String, SourceValue[Value]]): Source[IO] =
    TestModel.source[IO]("env")(keys => () => Right(values.filter((key, _) => keys.contains(key))))

  /**
   * A sub-blueprint is a value: the same shape under any prefix.
   */
  private def endpoint(env: Source[IO], prefix: String): Endpoint[Load[IO, FieldLoadError]] =
    new Endpoint[Load[IO, FieldLoadError]] {
      def host = env(s"$prefix.host").load(string)
      def port = env(s"$prefix.port").load(int)
    }

  private def plan(env: Source[IO]): LoadPlan[IO, FieldLoadError | Missing, App[Resolved]] =
    LoadPlan.of[App](new App[Load[IO, FieldLoadError]] {
      def name   = env("name").load(string)
      def server = new Server[Load[IO, FieldLoadError]] {
        def host = env("server.host").load(string)
        def port = env("server.port").load(int)
        def tls  = new Tls[Load[IO, FieldLoadError]] {
          def enabled = env("server.tls.enabled").load(boolean)
        }
      }
      def db = endpoint(env, "db")
    })

  test("nested shapes load into nested values, named by their dotted paths") {
    val loaded = plan(source(values)).direct()().toOption.get
    val app    = loaded.value
    assertEquals(app.name, "app")
    assertEquals(
      (app.server.host, app.server.port, app.server.tls.enabled),
      ("api.internal", 8080, true)
    )
    assertEquals((app.db.host, app.db.port), ("db.internal", 5432))
    assertEquals(
      loaded.resolutions.map(_.declaration.field),
      Vector("name", "server.host", "server.port", "server.tls.enabled", "db.host", "db.port")
    )
    assertEquals(Inspection.safe(loaded).map(_.field), loaded.resolutions.map(_.declaration.field))
    assert(app.server eq app.server, "group members are built once")
    assertEquals(app.server.toString, "Server(loaded)")
  }

  test("detailed errors preserve nested field order and the original union") {
    val env = source(values.updated("server.port", SourceValue(StringValue("private"))) - "db.host")
    val failures: Vector[LoadIssue[FieldLoadError | Missing]] =
      plan(env).directDetailed()().left.toOption.get
    val reason =
      FieldLoadError.Decode(SourceKey(env, "server.port"), DecodeError.Expected("number", "string"))
    assertEquals(
      failures,
      Vector(LoadIssue(Some("server.port"), reason), LoadIssue(Some("db.host"), Missing("db.host")))
    )
    assertEquals(
      LoadErrors.fromIssues(failures).toString,
      "LoadErrors(server.port: decode failure at env[server.port] (expected number), db.host: missing)"
    )
  }

  test("a missing or failed nested field is reported by its path") {
    val missingPort = plan(source(values - "db.port")).direct()()
    assertEquals(missingPort, Left(Vector(Missing("db.port"))))
    val badTls =
      plan(source(values + ("server.tls.enabled" -> SourceValue(StringValue("yes"))))).direct()()
    assertEquals(
      badTls.left.map(_.map {
        case FieldLoadError.Decode(location, _) => location.key; case other => other
      }),
      Left(Vector("server.tls.enabled"))
    )
  }

  test("one sub-blueprint serves two groups under different prefixes") {
    trait Pair[F[+_]] { def primary: Endpoint[F]; def replica: Endpoint[F] }
    val env = source(
      Map(
        "primary.host" -> SourceValue(StringValue("a")),
        "primary.port" -> SourceValue(NumberValue(1)),
        "replica.host" -> SourceValue(StringValue("b")),
        "replica.port" -> SourceValue(NumberValue(2))
      )
    )
    val pair = LoadPlan.of[Pair](new Pair[Load[IO, FieldLoadError]] {
      def primary = endpoint(env, "primary")
      def replica = endpoint(env, "replica")
    })
    val loaded = pair.direct()().toOption.get.value
    assertEquals((loaded.primary.host, loaded.replica.host), ("a", "b"))
    assertEquals(
      pair.dependencies.map(_.key),
      Vector("primary.host", "primary.port", "replica.host", "replica.port")
    )
  }

  test("a view maps to a nested view") {
    val server: View[IO, Server[Resolved]] = View.of(plan(source(values))).map(_.server)
    assertEquals(server.load().port, 8080)
  }

  test(
    "a group declared by several consumer traits is one field, and each consumer narrows to it"
  ) {
    // Two consumers both want `server`; one wants it as the richer `Server`.
    trait Http[F[+_]]    { def server: Endpoint[F]                    }
    trait Tracing[F[+_]] { def server: Server[F]; def name: F[String] }
    trait Both[F[+_]] extends Http[F] with Tracing[F] { def db: Endpoint[F] }
    val env  = source(values)
    val both = LoadPlan.of[Both](new Both[Load[IO, FieldLoadError]] {
      def name   = env("name").load(string)
      def server = new Server[Load[IO, FieldLoadError]] {
        def host = env("server.host").load(string)
        def port = env("server.port").load(int)
        def tls  = new Tls[Load[IO, FieldLoadError]] {
          def enabled = env("server.tls.enabled").load(boolean)
        }
      }
      def db = endpoint(env, "db")
    })
    assertEquals(both.declarations.map(_.field).count(_.startsWith("server.")), 3)
    val view                                       = View.of(both)
    val http: View[IO, Http[Resolved]]             = view.map(identity)
    val tracing: View[IO, Tracing[Resolved]]       = view.map(identity)
    val endpointOnly: View[IO, Endpoint[Resolved]] = view.map(_.server)
    assertEquals(http.load().server.host, "api.internal")
    assertEquals(tracing.load().server.tls.enabled, true)
    assertEquals(endpointOnly.load().port, 8080)
    val loaded = view.load()
    assert(
      (loaded: Http[Resolved]).server eq (loaded: Tracing[Resolved]).server,
      "one group instance behind both consumers"
    )
  }

  test("a shape that nests itself, or nests a class, is rejected at compile time") {
    val recursive = compileErrors("""
      trait Node[F[+_]] { def value: F[Int]; def child: Node[F] }
      LoadPlan.of[Node](new Node[Load[IO, FieldLoadError]] {
        def value = source(values)("x").load(int)
        def child = this
      })
    """)
    assert(recursive.contains("contains itself"), recursive)
    val classShape = compileErrors("""
      class Box[F[+_]]
      trait Holder[F[+_]] { def box: Box[F] }
      LoadPlan.of[Holder](new Holder[Load[IO, FieldLoadError]] { def box = new Box })
    """)
    assert(classShape.contains("a nested shape must be a trait"), classShape)
  }

  test("a member whose name contains a dot cannot take a nested field's name") {
    val ambiguous = compileErrors("""
      trait Host[F[+_]] { def host: F[String] }
      trait Clash[F[+_]] { def server: Host[F]; def `server.host`: F[String] }
      LoadPlan.of[Clash](new Clash[Load[IO, FieldLoadError]] {
        def server = new Host[Load[IO, FieldLoadError]] {
          def host = source(values)("a").load(string)
        }
        def `server.host` = source(values)("b").load(string)
      })
    """)
    assert(ambiguous.contains("Config field names must be unique: server.host"), ambiguous)
  }

}
