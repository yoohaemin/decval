/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.examples

import zio.{ UIO, ZIO }

import decval.*
import ZIOAccess.{ Loader, given }

/**
 * Operator overrides with an audit trail: defaults from HOCON, overrides in a versioned store that
 * wins when present, and a manager that validates writes with the same decoder the loader uses. The
 * store is the in-memory one; a deployment implements the five-method `VersionedStore` over its
 * database.
 */
object OperatorOverrides {

  final case class Edit(actor: String, reason: String)

  /**
   * One model for HOCON defaults, the override store and its administration.
   */
  object ops extends JsonModel with TypesafeHoconParsing with Management

  /**
   * The operator-tunable settings.
   */
  trait Settings[F[+_]] {

    /**
     * Connection pool size.
     */
    def maxConnections: F[Int]

    /**
     * Maintenance mode flag.
     */
    def maintenance: F[Boolean]

    /**
     * Vendor API key, sensitive, never overridden.
     */
    def apiKey: F[String]

  }

  /**
   * The HOCON defaults the demo ships.
   */
  val defaults: String =
    """server { maxConnections = 50 }
      |features { maintenance = false }
      |vendor { apiKey = "example-only-sentinel" }
      |""".stripMargin

  /**
   * The operator's console: the settings plan, the override store, and a manager that writes
   * through the plan's own decoders. The plan reads the store on every load, so a write shows on
   * the next read.
   */
  final class Console(
    /**
     * The override store.
     */
    val store: ops.VersionedStore[UIO, Edit, Edit],
    /**
     * The store as a source, first in every fallback chain.
     */
    val overrides: ops.Source[UIO],
    /**
     * The settings, read from the store and the defaults on every load.
     */
    val plan: LoadPlan[UIO, FieldLoadError | Missing, Settings[Resolved]],
    /**
     * Writes validated by the plan's own decoders.
     */
    val manager: ops.StoreManager[UIO, Edit, Edit]
  ) {

    private val operator = Edit("operator@example", "example session")

    /**
     * Writes an override; the next load reads it.
     */
    def set(field: String, value: ops.Value, expected: ExpectedRevision): UIO[String] =
      manager.set(field, value, expected, operator).flatMap {
        case Left(error)   => ZIO.succeed(s"set $field rejected: $error")
        case Right(change) => ZIO.succeed(s"set $field -> revision ${change.revision}")
      }

    /**
     * Drops an override at a known revision.
     */
    def remove(field: String, revision: Long): UIO[String] =
      manager.remove(field, ExpectedRevision.Exact(revision), operator).flatMap {
        case Left(error) => ZIO.succeed(s"remove $field rejected: $error")
        case Right(_)    => ZIO.succeed(s"removed override for $field")
      }

    /**
     * The current settings with provenance.
     */
    def show: UIO[Vector[String]] =
      plan.direct().map(_.fold(errors => Vector(s"rejected: $errors"), Support.report(_)))

    /**
     * Who changed a field, when and why.
     */
    def history(field: String): UIO[Vector[String]] =
      manager
        .history(field, Set.empty)
        .map(
          _.fold(
            error => Vector(error.toString),
            _.map(entry =>
              s"r${entry.revision} ${entry.value.fold("removed")(_.render)} by ${entry.change.actor}"
            )
          )
        )

    /**
     * Every field's override state.
     */
    def overridesView(readable: Set[String] = Set.empty): UIO[Vector[String]] =
      manager
        .overrides(readable)
        .map(
          _.fold(
            error => Vector(error.toString),
            _.map(field =>
              s"${field.field}: ${field.currentValue.render} rev=${field.currentRevision}"
            )
          )
        )

  }

  /**
   * Starts the console over fresh defaults and an empty store.
   */
  def open(
    hocon: String = defaults
  ): UIO[Either[Throwable | Vector[FieldLoadError | Missing], Console]] =
    ops.TypesafeConfigSource.parse(hocon) match {
      case Left(error)     => ZIO.succeed(Left(error))
      case Right(snapshot) =>
        ops.InMemoryVersionedStore.make[Edit](ZIOAccess).flatMap { store =>
          val base      = ops.TypesafeConfigSource.source[UIO]("application.conf", snapshot)
          val overrides = ops.StoredSource("overrides", store)
          val plan      = LoadPlan.of[Settings](new Settings[Loader] {

            def maxConnections: Loader[Int] =
              overrides("server.maxConnections")
                .load(ops.int)
                .orElse(base("server.maxConnections").load(ops.int))

            def maintenance: Loader[Boolean] =
              overrides("features.maintenance")
                .load(ops.boolean)
                .orElse(base("features.maintenance").load(ops.boolean))

            def apiKey: Loader[String] =
              base("vendor.apiKey").sensitive.load(ops.string)

          })
          // The startup check: the console opens only over settings that load.
          plan
            .direct()
            .map(
              _.map(_ =>
                new Console(
                  store,
                  overrides,
                  plan,
                  ops.StoreManager(plan.declarations, overrides, Set.empty)
                )
              )
            )
        }
    }

  @main def runOperatorOverrides(): Unit =
    Support.unsafeRun(open().flatMap {
      case Left(problem)  => ZIO.succeed(println(s"could not start: $problem"))
      case Right(console) =>
        for {
          before  <- console.show
          _       <- ZIO.succeed(before.foreach(println))
          applied <- console.set("maintenance", ops.BooleanValue(true), ExpectedRevision.Absent)
          _       <- ZIO.succeed(println(applied))
          after   <- console.show
          _       <- ZIO.succeed(after.foreach(println))
          trail   <- console.history("maintenance")
          _       <- ZIO.succeed(trail.foreach(println))
        } yield ()
    })

}
