/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.examples

import zio.{ Ref, Task, UIO, ZIO }

import decval.*
import decval.flatModel.{ boolean, int, string }
import ZQueryAccess.{ Loader, given }

/**
 * A remote parameter store where every key is a network call: direct loads through ZQuery
 * deduplicate the keys and fetch them in batches, and the client only has to honour the provider's
 * page size.
 */
object ParameterStore {

  /**
   * Stands in for an SSM/Consul client: `getParameters` accepts at most ten names per call.
   */
  final class FakeClient(values: Map[String, String], calls: Ref[Vector[Vector[String]]]) {

    /**
     * Names per call the provider accepts.
     */
    val pageSize = 10

    /**
     * Fetches names in pages and records each page.
     */
    def getParameters(names: Vector[String]): Task[Map[String, String]] =
      ZIO
        .foreach(names.grouped(pageSize).toVector) { page =>
          calls.update(_ :+ page).as(page.flatMap(name => values.get(name).map(name -> _)).toMap)
        }
        .map(_.foldLeft(Map.empty[String, String])(_ ++ _))

    /**
     * The pages requested so far.
     */
    def recordedCalls: Task[Vector[Vector[String]]] = calls.get

  }

  /**
   * Builds a fake client that records every page it is asked for.
   */
  object FakeClient {

    /**
     * A client over fixed values.
     */
    def make(values: Map[String, String]): Task[FakeClient] =
      Ref.make(Vector.empty[Vector[String]]).map(new FakeClient(values, _))

  }

  /**
   * The batching effect every loader in this example runs in.
   */
  type Query[A] = ZQueryAccess.Query[A]

  /**
   * The store as a batching source: all keys read in one step arrive in one `getParameters` call,
   * paged by the client.
   */
  def source(client: FakeClient): UIO[flatModel.Source[Query]] =
    ZQueryAccess.source(flatModel)("parameter-store") { names =>
      client
        .getParameters(names)
        .map(_.map((name, value) => name -> SourceValue(flatModel.StringValue(value))))
    }

  /**
   * Database connection settings.
   */
  trait Db[F[+_]] {

    /**
     * Host name.
     */
    def host: F[String]

    /**
     * Port.
     */
    def port: F[Int]

    /**
     * Database name.
     */
    def name: F[String]

    /**
     * Database user.
     */
    def user: F[String]

  }

  /**
   * Cache connection settings.
   */
  trait Cache[F[+_]] {

    /**
     * Host name.
     */
    def host: F[String]

    /**
     * Port.
     */
    def port: F[Int]

    /**
     * Entry time to live in seconds.
     */
    def ttlSeconds: F[Int]

  }

  /**
   * Queue settings.
   */
  trait Queue[F[+_]] {

    /**
     * Queue URL.
     */
    def url: F[String]

    /**
     * Messages per receive.
     */
    def batch: F[Int]

  }

  /**
   * Nested shapes: `db` and `cache` both have a `host` and a `port`, each loaded from its own key.
   */
  trait Service[F[+_]] {

    /**
     * Database settings.
     */
    def db: Db[F]

    /**
     * Cache settings.
     */
    def cache: Cache[F]

    /**
     * Queue settings.
     */
    def queue: Queue[F]

    /**
     * Deployment region.
     */
    def region: F[String]

    /**
     * Deployment stage.
     */
    def stage: F[String]

    /**
     * Log level name.
     */
    def logLevel: F[String]

    /**
     * Reads the same key as `db.host`: deduplicated, not fetched twice.
     */
    def replicaHost: F[String]

    /**
     * Whether metrics are emitted.
     */
    def metricsEnabled: F[Boolean]

  }

  /**
   * The service's settings from the store, every key a parameter path.
   */
  def plan(
    store: flatModel.Source[Query]
  ): LoadPlan[Query, FieldLoadError | Missing, Service[Resolved]] =
    LoadPlan.of[Service](new Service[Loader] {
      def db = new Db[Loader] {
        def host = store("/app/db/host").load(string)
        def port = store("/app/db/port").load(int)
        def name = store("/app/db/name").load(string)
        def user = store("/app/db/user").load(string)
      }
      def cache = new Cache[Loader] {
        def host       = store("/app/cache/host").load(string)
        def port       = store("/app/cache/port").load(int)
        def ttlSeconds = store("/app/cache/ttl").load(int)
      }
      def queue = new Queue[Loader] {
        def url   = store("/app/queue/url").load(string)
        def batch = store("/app/queue/batch").load(int)
      }
      def region         = store("/app/region").load(string)
      def stage          = store("/app/stage").load(string)
      def logLevel       = store("/app/log/level").load(string)
      def replicaHost    = store("/app/db/host").load(string)
      def metricsEnabled = store("/app/metrics/enabled").load(boolean)
    })

  /**
   * The parameters the demo serves.
   */
  val values: Map[String, String] = Map(
    "/app/db/host"         -> "db.internal",
    "/app/db/port"         -> "5432",
    "/app/db/name"         -> "app",
    "/app/db/user"         -> "svc",
    "/app/cache/host"      -> "cache.internal",
    "/app/cache/port"      -> "6379",
    "/app/cache/ttl"       -> "300",
    "/app/queue/url"       -> "https://queue.internal/app",
    "/app/queue/batch"     -> "25",
    "/app/region"          -> "eu-west-1",
    "/app/stage"           -> "prod",
    "/app/log/level"       -> "info",
    "/app/metrics/enabled" -> "true"
  )

  /**
   * Loads directly and reports the calls the client saw.
   */
  def load(
    values: Map[String, String] = values
  ): Task[
    (Either[Vector[FieldLoadError | Missing], Loaded[Service[Resolved]]], Vector[Vector[String]])
  ] =
    for {
      client <- FakeClient.make(values)
      store  <- source(client)
      loaded <- plan(store).direct().run
      calls  <- client.recordedCalls
    } yield (loaded, calls)

  @main def runParameterStore(): Unit = {
    val (loaded, calls) = Support.unsafeRun(load())
    loaded.foreach(l => Support.report(l).foreach(println))
    println(
      s"${calls.size} calls to the parameter store for ${calls.map(_.size).sum} distinct keys"
    )
  }

}
