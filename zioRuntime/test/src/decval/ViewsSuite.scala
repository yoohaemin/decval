/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite
import zio.*

object ViewShapes {

  trait Server[F[+_]] { def port: F[Int] }

  trait Database[F[+_]] { def url: F[String] }

  /**
   * A view over both, extending a view: checks registered for `Server` apply here too.
   */
  trait Admin[F[+_]] extends Server[F] { def operator: F[String] }

  trait Marker[F[+_]]

  trait All[F[+_]] extends Admin[F] with Database[F] with Marker[F]

}

final class ViewsSuite extends FunSuite {

  import ViewShapes.*
  import ZIOAccess.Loader

  object file extends JsonModel

  private def run[E, A](effect: ZIO[Any, E, A]): A =
    Unsafe.unsafe(implicit unsafe => Runtime.default.unsafe.run(effect).getOrThrowFiberFailure())

  /**
   * Sources that record each label read, over values that tests change between loads.
   */
  private final class Fixture(
    val reads: Ref[Vector[String]],
    val values: Ref[Map[String, file.Value]]
  ) {

    private def source(label: String) = ZIOAccess.source(file)(label)(keys =>
      reads.update(_ :+ label) *> values.get.map(current =>
        keys.flatMap(key => current.get(key).map(key -> SourceValue(_))).toMap
      )
    )

    private val server = source("server")

    private val admin = source("admin")

    private val database = source("database")

    final class Blueprint extends All[Loader] {

      def port = server("port").load(file.int)

      def operator = admin("operator").load(file.string)

      def url = database("url").load(file.string)

    }

    val views = ZIOAccess.views[All](new Blueprint)

    def labels: UIO[Vector[String]] = reads.getAndSet(Vector.empty)

  }

  private val fixture =
    for {
      reads  <- Ref.make(Vector.empty[String])
      values <- Ref.make(
        Map[String, file.Value](
          "port"     -> file.NumberValue(8080),
          "operator" -> file.StringValue("ops"),
          "url"      -> file.StringValue("postgres://db")
        )
      )
    } yield new Fixture(reads, values)

  test("an aggregate cannot silently lose required fields and startup checks") {
    val errors = compileErrors("""
      trait Root[F[+_]](n: Int) extends Server[F] { def required: F[Int] }
      ZIOAccess.views[Root](new Root[ZIOAccess.Loader](0) {
        def port: ZIOAccess.Loader[Int] = ???
        def required: ZIOAccess.Loader[Int] = ???
      }).validate[Root](_ => Vector("always reject"))
    """)
    assert(errors.contains("cannot take parameters"), errors)
  }

  test("empty root shapes have a field diagnostic") {
    val errors = compileErrors("ZIOAccess.views[Marker](new Marker[ZIOAccess.Loader] {})")
    assert(errors.contains("has no loadable fields"), errors)
  }

  test("startup and later view failures retain the logical field") {
    val (startup, later) = run(for {
      f       <- fixture
      env     <- f.views.environment
      _       <- f.values.update(_ - "port")
      startup <- f.views.environment.flip
      later   <- env.get[View[UIO, Server[Resolved]]].attemptLoad
    } yield (startup, later))
    val expected = Vector(LoadIssue(Some("port"), Missing("port")))
    assertEquals(startup.issues, expected)
    assertEquals(later.left.toOption.get.issues, expected)
  }

  test("each view reads only the sources its own shape needs, on every load") {
    val (labels, values) = run(
      for {
        fixture     <- fixture
        environment <- fixture.views.environment
        startup     <- fixture.labels
        server      <- environment.get[View[UIO, Server[Resolved]]].load
        serverReads <- fixture.labels
        database    <- environment.get[View[UIO, Database[Resolved]]].load
        dbReads     <- fixture.labels
        admin       <- environment.get[View[UIO, Admin[Resolved]]].load
        adminReads  <- fixture.labels
        _           <- fixture.values.update(_.updated("port", file.NumberValue(9090)))
        all         <- environment.get[View[UIO, All[Resolved]]].load
        allReads    <- fixture.labels
      } yield (
        Vector(startup, serverReads, dbReads, adminReads, allReads),
        (server.port, database.url, admin.operator, all.port)
      )
    )
    assertEquals(
      labels,
      Vector(
        Vector("server", "admin", "database"),
        Vector("server"),
        Vector("database"),
        Vector("server", "admin"),
        Vector("server", "admin", "database")
      )
    )
    assertEquals(values, (8080, "postgres://db", "ops", 9090))
  }

  test("the environment holds exactly the shapes with fields, each under its own type") {
    val views = run(fixture).views
    val _: Views[
      All,
      View[UIO, All[Resolved]] & View[UIO, Admin[Resolved]] & View[UIO, Server[Resolved]] &
        View[UIO, Database[Resolved]]
    ]               = views
    val environment = run(views.environment)
    // `Marker` declares no field, so it is no view.
    assertEquals(environment.size, 4)
  }

  test("a check runs on its shape and the shapes extending it, never on others") {
    val checked          = new java.util.concurrent.ConcurrentLinkedQueue[String]
    val (outcomes, seen) = run(
      for {
        fixture <- fixture
        views = fixture.views.validate[Server] { server =>
          checked.add(s"server:${server.port}")
          Vector(s"port ${server.port} is reserved").filter(_ => server.port == 1)
        }
        environment <- views.environment
        _           <- ZIO.succeed(checked.clear())
        _           <- environment.get[View[UIO, Database[Resolved]]].load
        _           <- environment.get[View[UIO, Server[Resolved]]].load
        _           <- environment.get[View[UIO, Admin[Resolved]]].load
        _           <- fixture.values.update(_.updated("port", file.NumberValue(1)))
        attempted   <- environment.get[View[UIO, Admin[Resolved]]].attemptLoad
        rejected    <- environment.get[View[UIO, Admin[Resolved]]].load.exit
        database    <- environment.get[View[UIO, Database[Resolved]]].load.exit
      } yield (
        (
          rejected.causeOption.flatMap(_.dieOption).collect { case r: RejectedLoad => r.errors },
          attempted.left.map(_.errors),
          database.isSuccess
        ),
        checked.toArray.toVector
      )
    )
    assertEquals(
      outcomes,
      (Some(Vector("port 1 is reserved")), Left(Vector("port 1 is reserved")), true)
    )
    assertEquals(seen, Vector("server:8080", "server:8080", "server:1", "server:1"))
  }

  test("the startup check reads the whole aggregate once and fails with every error") {
    val errors = run(for {
      fixture <- fixture
      _       <- fixture.values.update(_ - "url")
      views = fixture.views
        .validate[Admin](admin => Vector(s"operator ${admin.operator} is unknown"))
        .validate[All](_ => Vector("never runs on a plan that fails"))
      failed <- views.environment.flip.map(_.errors)
      _      <- fixture.values.update(_.updated("url", file.StringValue("postgres://db")))
      checks <- views.environment.flip.map(_.errors)
      reads  <- fixture.labels
    } yield (failed, checks, reads))
    assertEquals(errors._1, Vector(Missing("url")))
    assertEquals(
      errors._2,
      Vector("operator ops is unknown", "never runs on a plan that fails")
    )
    assertEquals(errors._3, Vector("server", "admin", "database", "server", "admin", "database"))
  }

  test("a check for a shape the aggregate does not extend is a compile error") {
    val errors = compileErrors(
      """{
        trait Other[F[+_]] { def x: F[Int] }
        run(fixture).views.validate[Other](_ => Vector.empty)
      }"""
    )
    assert(errors.contains("must extend the requested view"), errors)
  }

}

final class WideViewsSuite extends FunSuite {

  object file extends JsonModel

  private def run[E, A](effect: ZIO[Any, E, A]): A =
    Unsafe.unsafe(implicit unsafe => Runtime.default.unsafe.run(effect).getOrThrowFiberFailure())

  private def numbered(reads: Ref[Vector[String]]) =
    ZIOAccess.source(file)("numbers")(keys =>
      reads
        .update(_ ++ keys)
        .as(keys.map(key => key -> SourceValue(file.NumberValue(key.length))).toMap)
    )

  test("an aggregate of 130 views builds one reader per view, each reading only its fields") {
    import WideAggregate.*
    val (size, keys, value) = run(for {
      reads <- Ref.make(Vector.empty[String])
      source = numbered(reads)
      environment <- ZIOAccess
        .views[Aggregate](new Blueprint[ZIOAccess.Effect, FieldLoadError](source(_).load(file.int)))
        .validate[View7](view => Vector("field7_0 is long").filter(_ => view.field7_0 > 100))
        .environment
      _     <- reads.set(Vector.empty)
      view  <- environment.get[View[UIO, View57[Resolved]]].load
      keys  <- reads.get
      _     <- environment.get[View[UIO, View129[Resolved]]].load
      whole <- environment.get[View[UIO, Aggregate[Resolved]]].load
    } yield (environment.size, keys, (view.field57_3, whole.field129_0)))
    assertEquals(size, 131)
    assertEquals(keys, (0 until 4).map(f => s"field57_$f").toVector)
    assertEquals(value, ("field57_3".length, "field129_0".length))
  }

  test("the 420-field LargeConfig aggregate has a view per consumer trait") {
    import decval.LargeConfig.*
    val (size, keys) = run(for {
      reads <- Ref.make(Vector.empty[String])
      source = numbered(reads)
      environment <- ZIOAccess
        .views[AllConfig](
          new Blueprint[ZIOAccess.Effect, FieldLoadError]((key, _) => source(key).load(file.int))
        )
        .environment
      _    <- reads.set(Vector.empty)
      _    <- environment.get[View[UIO, Consumer3[Resolved]]].load
      keys <- reads.get
    } yield (environment.size, keys))
    assertEquals(size, 8)
    assertEquals(keys, (180 until 240).map(i => s"value$i").toVector)
  }

}
