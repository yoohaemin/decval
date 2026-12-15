/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.examples

import java.net.URI

import zio.Duration

import decval.*
import DirectAccess.Loader

/**
 * A twelve-factor service: environment variables win, `application.conf` supplies the rest. Two
 * models, one per representation; the same decoder blocks mixed into both; cross-field validation;
 * startup fails with every problem at once; inspection redacts the password.
 */
object TwelveFactor {

  /**
   * Environment variables, with the service decoders and ZIO durations.
   */
  object environment extends FlatModel with ServiceDecoders with ZIODuration

  /**
   * The HOCON file, with the same decoders plus chunks.
   */
  object file extends JsonModel with TypesafeHoconParsing with ServiceDecoders with ZIODecoders

  /**
   * The service's settings: the environment wins, the file fills in.
   */
  trait ServiceConfig[F[+_]] {

    /**
     * Listening port.
     */
    def port: F[Port]

    /**
     * Database URL.
     */
    def databaseUrl: F[URI]

    /**
     * Database password, sensitive.
     */
    def databasePassword: F[String]

    /**
     * Per-request timeout.
     */
    def requestTimeout: F[Duration]

    /**
     * Grace period on shutdown; must exceed the request timeout.
     */
    def shutdownTimeout: F[Duration]

  }

  /**
   * A cross-field validation failure.
   */
  final case class Inconsistent(message: String)

  /**
   * Everything this plan can fail with: a field, a missing field, or an inconsistency between
   * fields.
   */
  type Problem = FieldLoadError | Missing | Inconsistent

  /**
   * The loaders: each setting from the environment, falling back to the file.
   */
  final class Blueprint(env: environment.Source[Resolved], conf: file.Source[Resolved])
      extends ServiceConfig[Loader] {

    override def port: Loader[Port] =
      env("SERVER_PORT").load(environment.port).orElse(conf("server.port").load(file.port))

    override def databaseUrl: Loader[URI] =
      env("DATABASE_URL")
        .load(environment.absoluteUri)
        .orElse(conf("database.url").load(file.absoluteUri))

    override def databasePassword: Loader[String] =
      env("DATABASE_PASSWORD").sensitive
        .load(environment.string)
        .orElse(conf("database.password").sensitive.load(file.string))

    override def requestTimeout: Loader[Duration] =
      env("TIMEOUTS_REQUEST")
        .load(environment.duration)
        .orElse(conf("timeouts.request").load(file.duration))

    override def shutdownTimeout: Loader[Duration] =
      env("TIMEOUTS_SHUTDOWN")
        .load(environment.duration)
        .orElse(conf("timeouts.shutdown").load(file.duration))

  }

  /**
   * The HOCON file the demo ships.
   */
  val defaultConf: String =
    """server { port = 8080 }
      |database { url = "postgres://db.internal:5432/app", password = "from-file" }
      |timeouts { request = "30 seconds", shutdown = "45 seconds" }
      |""".stripMargin

  /**
   * The validated plan over the given environment and file text; fails if the file does not parse.
   */
  def plan(
    variables: Map[String, String],
    hocon: String
  ): Either[Throwable, LoadPlan[Resolved, Problem, ServiceConfig[Resolved]]] =
    file.TypesafeConfigSource.parse(hocon).map { snapshot =>
      val env = environment.source[Resolved]("env")(keys =>
        Right(keys.flatMap(key => variables.get(key).map(key -> _)).toMap)
      )
      val conf = file.TypesafeConfigSource.source[Resolved]("application.conf", snapshot)
      LoadPlan.of[ServiceConfig](new Blueprint(env, conf)).validate[Problem] { loaded =>
        val config = loaded.value
        Vector(
          Inconsistent(
            s"shutdown timeout ${config.shutdownTimeout} is shorter than " +
              s"request timeout ${config.requestTimeout}"
          )
        ).filter(_ => config.shutdownTimeout.compareTo(config.requestTimeout) < 0)
      }
    }

  /**
   * Loads the configuration by reading its sources now.
   */
  def load(
    variables: Map[String, String],
    hocon: String = defaultConf
  ): Either[Vector[Problem] | Throwable, Loaded[ServiceConfig[Resolved]]] =
    plan(variables, hocon).left.map(identity[Vector[Problem] | Throwable]).flatMap(_.direct())

  @main def runTwelveFactor(): Unit =
    load(sys.env) match {
      case Right(loaded) =>
        println(s"listening on ${loaded.value.port.value}")
        Support.report(loaded).foreach(println)
      case Left(problems) =>
        println(s"configuration rejected: $problems")
        sys.exit(1)
    }

}
