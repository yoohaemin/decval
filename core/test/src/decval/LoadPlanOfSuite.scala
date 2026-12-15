/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import TestModel.*

import munit.FunSuite

final class LoadPlanOfSuite extends FunSuite {

  import EvalAccess.{ fixedLoader, given }

  type IO[A] = EvalAccess.Effect[A]

  final case class EnvError(name: String, message: String)

  final case class DBError(key: String, message: String)

  private def missing[A](declaration: SourceDeclaration): Loader[IO, Nothing, A, Boolean] =
    fixedLoader(declaration)(LoadResult.NotFound(declaration.source))

  private def failure[A, E](error: E): Loader[IO, E, A, Boolean] =
    fixedLoader(TestSources.declaration.configMap("test", StringType))(LoadResult.Failed(error))

  private def hardcoded[A](value: A): Loader[IO, Nothing, A, Boolean] =
    fixedLoader(TestSources.declaration.hardcoded(StringType, sensitive = false))(
      LoadResult.Found(value, TestSources.resolution.Hardcoded)
    )

  trait ServerConfig[F[+_]] {

    def port: F[Int]

    def host: F[String]

  }

  trait DbConfig[F[+_]] {

    def dbUrl: F[String]

    def poolSize: F[Int]

  }

  trait AppConfig[F[+_]] extends ServerConfig[F] with DbConfig[F]

  trait HostConfig[F[+_]] {

    def host: F[String]

  }

  test("a shared factory preserves precise errors and binds each blueprint independently") {
    final class Blueprint(val name: String) extends HostConfig[Load[IO, Any]] {
      def host: Loader[IO, EnvError, String, Boolean] =
        fixedLoader(TestSources.declaration.hardcoded(StringType, sensitive = false))(
          LoadResult.Found(name, TestSources.resolution.Hardcoded)
        )
    }
    def derive(blueprint: Blueprint) = LoadPlan.of[HostConfig](blueprint)
    val first: LoadPlan[IO, EnvError | Missing, HostConfig[Resolved]] =
      derive(new Blueprint("first"))
    val second = derive(new Blueprint("second"))
    assertEquals(second.direct()().map(_.value.host), Right("second"))
    assertEquals(first.direct()().map(_.value.host), Right("first"))
  }

  test("optional fields omit Missing from the plan error union") {
    trait OptionalConfig[F[+_]] { def host: F[Option[String]] }
    val blueprint = new OptionalConfig[Load[IO, Nothing]] {
      def host: decval.Loader[IO, Nothing, Option[String], false] =
        missing[String](TestSources.declaration.configMap("host", StringType)).optionalIfMissing
    }
    val plan: LoadPlan[IO, Nothing, OptionalConfig[Resolved]] =
      LoadPlan.of[OptionalConfig](blueprint)
    val fallback = new OptionalConfig[Load[IO, Nothing]] {
      def host: decval.Loader[IO, Nothing, Option[String], false] = missing[String](
        TestSources.declaration.configMap("host", StringType)
      ).optionalIfMissing.orElse[Option[String], Nothing, false](blueprint.host)
    }
    val combined: LoadPlan[IO, Nothing, OptionalConfig[Resolved]] =
      LoadPlan.of[OptionalConfig](fallback)
    assertEquals(plan.declarations.size, combined.declarations.size)
  }

  test("loads all successful fields into stable Resolved config") {
    var count = 0

    def counting[A](value: A): Loader[IO, Nothing, A, Boolean] =
      fixedLoader(TestSources.declaration.hardcoded(StringType, sensitive = false)) {
        count += 1
        LoadResult.Found(value, TestSources.resolution.Hardcoded)
      }

    val blueprint =
      new AppConfig[Load[IO, Nothing]] {
        def port: Loader[IO, Nothing, Int, Boolean] =
          counting(8080)

        def host: Loader[IO, Nothing, String, Boolean] =
          counting("localhost")

        def dbUrl: Loader[IO, Nothing, String, Boolean] =
          counting("jdbc:test")

        def poolSize: Loader[IO, Nothing, Int, Boolean] =
          counting(8)
      }

    val loaded: IO[Either[Vector[Nothing | Missing], Loaded[AppConfig[Resolved]]]] =
      LoadPlan.of[AppConfig](blueprint).direct()

    val result = loaded()
    assertEquals(count, 4)

    val config = result.toOption.get
    assertEquals(config.value.port, 8080)
    assertEquals(config.value.host, "localhost")
    assertEquals(config.value.dbUrl, "jdbc:test")
    assertEquals(config.value.poolSize, 8)
    assertEquals(
      config.resolutions.map(_.declaration.field),
      Vector("port", "host", "dbUrl", "poolSize")
    )
    assertEquals(config.resolutions.size, 4)
    assertEquals(count, 4)
  }

  test("derives declarations from the same blueprint without loading values") {
    var count = 0

    def counting[A](value: A): Loader[IO, Nothing, A, Boolean] =
      fixedLoader(TestSources.declaration.configMap("server.value", StringType)) {
        count += 1
        LoadResult.Found(value, TestSources.resolution.Hardcoded)
      }

    val blueprint =
      new ServerConfig[Load[IO, Nothing]] {
        def port: Loader[IO, Nothing, Int, Boolean]    = counting(8080)
        def host: Loader[IO, Nothing, String, Boolean] = counting("localhost")
      }

    val declarations = LoadPlan.of[ServerConfig](blueprint).declarations

    assertEquals(count, 0)
    assertEquals(declarations.map(_.field), Vector("port", "host"))
    assertEquals(declarations.flatMap(_.sources).size, 2)
  }

  test("planAs evaluates the blueprint expression exactly once") {
    var blueprints = 0
    def blueprint  = {
      blueprints += 1
      new ServerConfig[Load[IO, Nothing]] {
        def port: Loader[IO, Nothing, Int, Boolean]    = hardcoded[Int](8080)
        def host: Loader[IO, Nothing, String, Boolean] = hardcoded[String]("localhost")
      }
    }

    val plan = LoadPlan.of[ServerConfig](blueprint)
    plan.direct()()
    assertEquals(plan.declarations.size, 2)
    assertEquals(blueprints, 1)
  }

  test("accumulates all field errors with precise union type") {
    val envError = EnvError("PORT", "missing")
    val dbError  = DBError("db.url", "missing")

    val blueprint =
      new AppConfig[Load[IO, EnvError | DBError]] {
        def port: Loader[IO, EnvError, Int, Boolean] =
          failure(envError)

        def host: Loader[IO, Nothing, String, Boolean] =
          hardcoded("localhost")

        def dbUrl: Loader[IO, DBError, String, Boolean] =
          failure(dbError)

        def poolSize: Loader[IO, Nothing, Int, Boolean] =
          hardcoded(8)
      }

    val loaded: IO[Either[Vector[EnvError | DBError | Missing], Loaded[AppConfig[Resolved]]]] =
      LoadPlan.of[AppConfig](blueprint).direct()

    assertEquals(loaded(), Left(Vector(envError, dbError)))
  }

  test(
    "falls back only for NotFound across three or more sources and records the winning resolution"
  ) {
    val winner =
      fixedLoader(TestSources.declaration.configMap("server.host", StringType))(
        LoadResult.Found(
          "from-file",
          TestSources.resolution.ConfigMap("server.host", StringValue("from-file"))
        )
      )

    val blueprint =
      new HostConfig[Load[IO, Nothing]] {
        def host: Loader[IO, Nothing, String, Boolean] =
          missing[String](
            TestSources.declaration.database("server.host", StringType)
          ).orElse(
            missing[String](
              TestSources.declaration.secretManager("server-host-current")
            )
          ).orElse(winner)
      }

    val loaded = LoadPlan.of[HostConfig](blueprint).direct()().toOption.get

    assertEquals(loaded.value.host, "from-file")
    assertEquals(
      loaded.resolutions.map(resolved => resolved.declaration.field -> resolved.resolution),
      Vector("host" -> TestSources.resolution.ConfigMap("server.host", StringValue("from-file")))
    )
    assertEquals(
      loaded.resolutions.head.declaration.sources.map(_.source),
      Vector(
        TestSources.location.Database("server.host"),
        TestSources.location.SecretManager("server-host-current"),
        TestSources.location.ConfigMap("server.host")
      )
    )
  }

  test("optional fallback reports the last declared source when all sources are missing") {
    trait OptionalConfig[F[+_]] {
      def host: F[Option[String]]
    }

    val blueprint =
      new OptionalConfig[Load[IO, Nothing]] {
        def host: Loader[IO, Nothing, Option[String], Boolean] =
          missing[String](
            TestSources.declaration.database("server.host", StringType)
          ).orElse(
            missing[String](
              TestSources.declaration.configMap("server.host", StringType)
            )
          ).optionalIfMissing
      }

    val loaded = LoadPlan.of[OptionalConfig](blueprint).direct()().toOption.get

    assertEquals(loaded.value.host, None)
    assertEquals(
      loaded.resolutions.map(resolved => resolved.declaration.field -> resolved.resolution),
      Vector(
        ("host", Resolution(TestSources.location.ConfigMap("server.host"), None, Map.empty, None))
      )
    )
    assertEquals(
      loaded.resolutions.head.declaration.sources.map(_.source),
      Vector(
        TestSources.location.Database("server.host"),
        TestSources.location.ConfigMap("server.host")
      )
    )
  }

  test("does not fall back after a terminal failure") {
    val error     = EnvError("HOST", "unreadable")
    val blueprint =
      new HostConfig[Load[IO, EnvError]] {
        def host: Loader[IO, EnvError, String, Boolean] =
          failure[String, EnvError](error)
            .orElse(hardcoded[String]("fallback"))
      }

    assertEquals(LoadPlan.of[HostConfig](blueprint).direct()(), Left(Vector(error)))
  }

  test("fallbacks may refer to blueprint vals defined later") {
    trait FallbackConfig[F[+_]] {
      def host: F[String]
      def proxy: F[Option[String]]
    }
    final class Sources extends FallbackConfig[Load[IO, Nothing]] {
      val host: Loader[IO, Nothing, String, Boolean] =
        missing[String](TestSources.declaration.database("server.host", StringType))
          .orElse(defaultHost)
      val proxy: Loader[IO, Nothing, Option[String], Boolean] =
        missing[String](
          TestSources.declaration.database("server.proxy", StringType)
        ).optionalIfMissing
      val defaultHost: Loader[IO, Nothing, String, Boolean] = hardcoded("localhost")
    }

    val loaded = LoadPlan.of[FallbackConfig](new Sources).direct()().toOption.get

    assertEquals((loaded.value.host, loaded.value.proxy), ("localhost", None))
    assertEquals(
      loaded.resolutions.map(_.resolution),
      Vector(
        TestSources.resolution.Hardcoded,
        Resolution(TestSources.location.Database("server.proxy"), None, Map.empty, None)
      )
    )
  }

  test("reports an unresolved field as Missing") {
    val blueprint =
      new HostConfig[Load[IO, Nothing]] {
        def host: Loader[IO, Nothing, String, Boolean] =
          missing[String](
            TestSources.declaration.configMap(
              "server.host",
              StringType
            )
          )
      }

    assertEquals(
      LoadPlan.of[HostConfig](blueprint).direct()(),
      Left(Vector(Missing("host")))
    )
  }

  test("loads loaders whose error type is a wildcard") {
    val blueprint = new HostConfig[Load[IO, Any]] {
      def host: Loader[IO, ?, String, Boolean] = hardcoded[String]("localhost")
    }

    assertEquals(
      LoadPlan.of[HostConfig](blueprint).direct()().map(_.value.host),
      Right("localhost")
    )
  }

  test(
    "an unannotated member keeps the blueprint's error type, and a foreign error type is " +
      "rejected at the member"
  ) {
    val precise = LoadPlan.of[HostConfig](new HostConfig[Load[IO, EnvError]] {
      def host = failure[String, EnvError](EnvError("HOST", "missing"))
    })
    val typed: LoadPlan[IO, EnvError | Missing, HostConfig[Resolved]] = precise
    assertEquals(typed.direct()(), Left(Vector(EnvError("HOST", "missing"))))
    val foreign = compileErrors(
      """new HostConfig[Load[IO, EnvError]] { def host = """ +
        """failure[String, DBError](DBError("db.url", "missing")) }"""
    )
    assert(foreign.contains("Found:") && foreign.contains("DBError"), foreign)
  }

  test("an access's Loader types a blueprint without naming the effect or the error") {
    val error =
      FieldLoadError.Decode(SourceKey(TestSources.ref("env"), "HOST"), DecodeError.Invalid("bad"))
    val plan = LoadPlan.of[HostConfig](new HostConfig[EvalAccess.Loader] {
      def host = failure[String, FieldLoadError](error)
    })
    val typed: LoadPlan[IO, FieldLoadError | Missing, HostConfig[Resolved]] = plan
    assertEquals(typed.direct()(), Left(Vector(error)))
    val widened = LoadPlan.of[HostConfig](new HostConfig[Load[IO, EnvError]] {
      def host = failure[String, EnvError](EnvError("HOST", "missing"))
    })
    // A plan's error type is an upper bound.
    val typedWidened: LoadPlan[IO, EnvError | DBError | Missing, HostConfig[Resolved]] = widened
    assertEquals(typedWidened.direct()(), Left(Vector(EnvError("HOST", "missing"))))
  }

  test("a blueprint's loaders load its members' own types, not a payload fixed by an alias") {
    val errors = compileErrors(
      """type Text[+A] = Loader[IO, Nothing, String, Boolean]
         LoadPlan.of[ServerConfig](new ServerConfig[Text] {
           def port = hardcoded("eighty")
           def host = hardcoded("api")
         })"""
    )
    assert(errors.contains("Blueprint field 'port' must be a decval.Loader"), errors)
    assert(errors.contains("that loads Int") && !errors.contains("'host'"), errors)
    val nulls = compileErrors(
      """type Absent[+A] = Loader[IO, Nothing, Null, Boolean]
         LoadPlan.of[ServerConfig](new ServerConfig[Absent] {
           def port = hardcoded(null)
           def host = hardcoded(null)
         })"""
    )
    assert(nulls.contains("Blueprint field 'port'") && !nulls.contains("'host'"), nulls)
    val matched = compileErrors(
      """type Swap[+A] = A match {
           case Int => Loader[IO, Nothing, String, Boolean]
           case _   => Loader[IO, Nothing, A, Boolean]
         }
         LoadPlan.of[ServerConfig](new ServerConfig[Swap] {
           def port = hardcoded("eighty")
           def host = hardcoded("api")
         })"""
    )
    assert(matched.contains("Blueprint field 'port'") && !matched.contains("'host'"), matched)
  }

  // Members rather than locals: only the compile errors below name them.
  trait Twice[F[+_]] { def port: F[F[Int]] }

  trait Listed[F[+_]] { def ports: F[List[F[Int]]] }

  test("a field's loader loads the field's value, not another loader of it") {
    val twice = compileErrors(
      "LoadPlan.of[Twice](new Twice[Load[IO, Nothing]] { def port = hardcoded(hardcoded(80)) })"
    )
    val listed = compileErrors(
      "LoadPlan.of[Listed](new Listed[Load[IO, Nothing]] " +
        "{ def ports = hardcoded(List(hardcoded(80))) })"
    )
    assert(twice.contains("Blueprint field 'port'") && twice.contains("loads Int"), twice)
    assert(listed.contains("Blueprint field 'ports'"), listed)
    // A loader-valued member, and a loader of a narrower type, are what their members declare.
    trait Deferred[F[+_]] { def port: F[Loader[IO, Nothing, Int, Boolean]]; def ports: F[Seq[Int]] }
    val deferred = LoadPlan.of[Deferred](new Deferred[Load[IO, Nothing]] {
      def port  = hardcoded(hardcoded(80))
      def ports = hardcoded(List(80, 443))
    })
    val config = deferred.direct()().toOption.get.value
    assertEquals(
      (config.port.run(((source, key) => source.lookup(key)))(), config.ports),
      (LoadResult.Found(80, TestSources.resolution.Hardcoded), Seq(80, 443))
    )
  }

  test("ignores concrete helper methods during discovery") {
    trait HelperConfig[F[+_]] {
      def port: F[Int]

      def isDefaultPort: Boolean =
        false

      // An overload, not `Object.equals`.
      def equals(scheme: String): Boolean = scheme == "http"

      def defaultPort: Int = 8080
      final val scheme     = "http"
      inline val retries   = 3
    }

    val blueprint =
      new HelperConfig[Load[IO, Nothing]] {
        def port: Loader[IO, Nothing, Int, Boolean] =
          hardcoded(8080)
      }

    val loaded = LoadPlan.of[HelperConfig](blueprint).direct()()
    val config = loaded.toOption.get.value
    assertEquals(config.port, 8080)
    assertEquals(config.isDefaultPort, false)
    assertEquals((config.defaultPort, config.scheme, config.retries), (8080, "http", 3))
    assert(config.equals("http") && !config.equals("https"))
    assert(config.equals(config: Any) && !config.equals(blueprint: Any))
  }

  test("each field keeps its own result whatever order traverse returns results in") {
    trait Ports[F[+_]] { def http: F[Int]; def admin: F[Int] }
    // Lawless on purpose: results come back in reverse.
    val reversed = new Access[Resolved] {
      def pure[A](a: A): A                                                 = a
      def map[A, B](fa: A)(f: A => B): B                                   = f(fa)
      def flatMap[A, B](fa: A)(f: A => B): B                               = f(fa)
      override def traverse[A, B](values: Vector[A])(f: A => B): Vector[B] =
        values.map(f).reverse
    }
    val values = Map("http" -> NumberValue(80), "admin" -> NumberValue(9000))
    val env    = source[Resolved]("env")(keys =>
      Right(keys.flatMap(key => values.get(key).map(key -> SourceValue(_))).toMap)
    )
    val plan = LoadPlan.of[Ports](new Ports[Load[Resolved, FieldLoadError]] {
      def http  = env("http").load(int)
      def admin = env("admin").load(int)
    })
    val loaded = plan.direct()(using reversed).toOption.get
    assertEquals((loaded.value.http, loaded.value.admin), (80, 9000))
    assertEquals(
      loaded.resolutions
        .map(resolved => resolved.declaration.field -> resolved.resolution.source.key)
        .toSet,
      Set("http" -> "http", "admin" -> "admin")
    )
  }

  test("loads abstract val members as config fields") {
    trait ValConfig[F[+_]] {
      val port: F[Int]
      def host: F[String]
    }
    val blueprint = new ValConfig[Load[IO, Nothing]] {
      val port: Loader[IO, Nothing, Int, Boolean]    = hardcoded[Int](8080)
      def host: Loader[IO, Nothing, String, Boolean] = hardcoded[String]("localhost")
    }

    assertEquals(
      LoadPlan.of[ValConfig](blueprint).declarations.map(_.field),
      Vector("port", "host")
    )
    assertEquals(LoadPlan.of[ValConfig](blueprint).direct()().toOption.get.value.port, 8080)
  }

  test("loads fields whose names the JVM encodes") {
    trait SymbolicConfig[F[+_]] { def `max-size`: F[Int] }
    val blueprint = new SymbolicConfig[Load[IO, Nothing]] {
      def `max-size`: Loader[IO, Nothing, Int, Boolean] = hardcoded[Int](10)
    }

    assertEquals(
      LoadPlan.of[SymbolicConfig](blueprint).declarations.map(_.field),
      Vector("max-size")
    )
    assertEquals(
      LoadPlan.of[SymbolicConfig](blueprint).direct()().toOption.get.value.`max-size`,
      10
    )
  }

  test("rejects unsupported config members and lists each one") {
    val errors = compileErrors("""
      trait BadConfig[F[+_]] {
        def host: F[String]
        def host(prefix: String): String = prefix
        def port(name: String): F[Int]
        def label: String
        val defaultPort: Int = 8080
      }

      val blueprint =
        new BadConfig[Load[IO, EnvError]] {
          def host: Loader[IO, EnvError, String, Boolean] = failure(EnvError("HOST", "missing"))
          def port(name: String): Loader[IO, EnvError, Int, Boolean] = failure(EnvError(name, "missing"))
          def label: String = "bad"
        }

      LoadPlan.of[BadConfig](blueprint)
    """)

    assert(errors.contains("port: abstract blueprint members must be nullary"))
    assert(errors.contains("host: config fields cannot be overloaded"))
    assert(errors.contains("label: abstract blueprint member must return F[A]"))
    assert(!errors.contains("defaultPort"), errors)
  }

  test("rejects blueprints that do not implement the config over loaders") {
    val duck = compileErrors("""
      final class Duck { def host: Loader[IO, Nothing, String, Boolean] = hardcoded("localhost") }
      LoadPlan.of[HostConfig](new Duck)
    """)
    val notLoaders = compileErrors(
      "LoadPlan.of[HostConfig](new HostConfig[Option] { def host = Some(\"localhost\") })"
    )
    assert(duck.contains("The blueprint must implement HostConfig[Load[F, E]]"), duck)
    assert(notLoaders.contains("The blueprint must implement HostConfig[Load[F, E]]"), notLoaders)
  }

  test("rejects empty config") {
    val errors = compileErrors("""
      trait EmptyConfig[F[+_]]

      val blueprint =
        new EmptyConfig[Load[IO, Nothing]] {}

      LoadPlan.of[EmptyConfig](blueprint)
    """)

    assert(errors.contains("Blueprint target has no loadable fields"))
  }

}
