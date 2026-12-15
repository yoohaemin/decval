/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.examples

import java.nio.file.{ Files, Path }
import scala.util.Try

import decval.*
import DirectAccess.Loader

/**
 * A Kubernetes deployment: a ConfigMap mounted as a directory (one file per key), a Secret as
 * environment variables recorded as metadata only, and HOCON defaults.
 */
object KubernetesDeployment {

  /**
   * The ConfigMap mounted as a directory: one file per key, text values.
   */
  object mounted extends FlatModel

  /**
   * The Secret as environment variables: text values, never recorded.
   */
  object secret extends FlatModel

  /**
   * The defaults file: HOCON into a JSON-shaped model.
   */
  object defaults extends JsonModel with TypesafeHoconParsing

  /**
   * The deployment's settings.
   */
  trait Deployment[F[+_]] {

    /**
     * Desired replica count.
     */
    def replicas: F[Int]

    /**
     * Log level name.
     */
    def logLevel: F[String]

    /**
     * Whether tracing is on.
     */
    def tracing: F[Boolean]

    /**
     * The database password, from the Secret only.
     */
    def databasePassword: F[String]

  }

  /**
   * The ConfigMap key is the file name.
   */
  def configMap(directory: Path): mounted.Source[Resolved] =
    mounted.source[Resolved]("configmap") { keys =>
      Try(keys.flatMap { key =>
        val file = directory.resolve(key)
        Option.when(Files.isRegularFile(file))(key -> Files.readString(file).trim)
      }.toMap).toEither
    }

  /**
   * Reads the Secret by environment variable name.
   */
  def secretEnvironment(variables: Map[String, String]): secret.Source[Resolved] =
    secret.source[Resolved]("secret")(keys =>
      Right(keys.flatMap(key => variables.get(key).map(key -> _)).toMap)
    )

  /**
   * The defaults file the demo ships.
   */
  val defaultsConf: String =
    """app { replicas = 2, logLevel = "info", tracing = false }
      |""".stripMargin

  /**
   * Parses the defaults and builds the plan over mount, Secret and defaults; fails only if the
   * defaults do not parse.
   */
  def wire(
    directory: Path,
    variables: Map[String, String],
    hocon: String = defaultsConf
  ): Either[Throwable, LoadPlan[Resolved, FieldLoadError | Missing, Deployment[Resolved]]] =
    defaults.TypesafeConfigSource.parse(hocon).map { snapshot =>
      val mount = configMap(directory)
      val env   = secretEnvironment(variables)
      val file  = defaults.TypesafeConfigSource.source[Resolved]("defaults.conf", snapshot)
      LoadPlan.of[Deployment](new Deployment[Loader] {
        def replicas: Loader[Int] =
          mount("app.replicas").load(mounted.int).orElse(file("app.replicas").load(defaults.int))
        def logLevel: Loader[String] =
          mount("app.logLevel")
            .load(mounted.string)
            .orElse(file("app.logLevel").load(defaults.string))
        def tracing: Loader[Boolean] =
          mount("app.tracing")
            .load(mounted.boolean)
            .orElse(file("app.tracing").load(defaults.boolean))
        // Secrets: never recorded, so even an allowlisted inspection shows no value.
        def databasePassword: Loader[String] =
          env("DATABASE_PASSWORD").sensitive.unrecorded.load(secret.string)
      })
    }

  @main def runKubernetesDeployment(): Unit = {
    val directory = Files.createTempDirectory("configmap")
    Files.writeString(directory.resolve("app.replicas"), "3\n")
    wire(directory, sys.env ++ Map("DATABASE_PASSWORD" -> "example")) match {
      case Left(error) => println(s"defaults.conf unreadable: $error")
      case Right(plan) =>
        plan.direct().foreach(loaded => Support.report(loaded).foreach(println))
    }
  }

}
