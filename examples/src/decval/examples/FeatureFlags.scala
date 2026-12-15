/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.examples

import java.nio.file.{ Files, Path }

import zio.{ Duration, UIO, ZIO }

import decval.*
import decval.jsoniterJsonModel.{ boolean, int, string, vector }
import ZIOAccess.{ Loader, given }

/**
 * Both views share one snapshot of a JSON file. A failed refresh preserves the previous snapshot.
 */
object FeatureFlags {

  /**
   * What the UI layer needs: one flag.
   */
  trait DarkMode[F[+_]] { def darkMode: F[Boolean] }

  /**
   * All the flags; `DarkMode` is the narrowed view a consumer holds.
   */
  trait Flags[F[+_]] extends DarkMode[F] {

    /**
     * Share of users in the rollout, 0 to 100.
     */
    def rolloutPercent: F[Int]

    /**
     * Users always in the rollout.
     */
    def allowList: F[Vector[String]]

  }

  /**
   * Read the whole set of declared keys together on each refresh.
   */
  def jsonFile(
    path: Path,
    interval: Duration
  ): UIO[LiveCache[UIO, jsoniterJsonModel.Source[UIO]]] = {
    val file = jsoniterJsonModel.documentSource[UIO](path.getFileName.toString)(
      ZIO.attemptBlocking(Files.readString(path)).either
    )
    val keys = LoadPlan.of[Flags](new Blueprint(file)).dependencies.map(_.key).distinct
    file.liveCache(keys, RefreshPolicy.every(interval))
  }

  /**
   * The flags from one JSON document.
   */
  final class Blueprint(source: jsoniterJsonModel.Source[UIO]) extends Flags[Loader] {

    override def darkMode = source("ui.darkMode").load(boolean)

    override def rolloutPercent = source("rollout.percent").load(int)

    override def allowList = source("rollout.allowList").load(vector(string))

  }

  /**
   * The readers of `Flags` and `DarkMode`, with the rollout's range checked on every read of
   * `Flags` and once at startup.
   */
  def views(source: jsoniterJsonModel.Source[UIO]) =
    ZIOAccess
      .views[Flags](new Blueprint(source))
      .validate[Flags](flags =>
        Vector(s"rollout ${flags.rolloutPercent}% is outside 0..100")
          .filter(_ => flags.rolloutPercent < 0 || flags.rolloutPercent > 100)
      )

  /**
   * The document the demo starts from.
   */
  val initial: String =
    """{ "ui": { "darkMode": false }, "rollout": { "percent": 10, """ +
      """"allowList": ["alice", "bob"] } }"""

  @main def runFeatureFlags(): Unit = {
    val path = Files.createTempFile("flags", ".json")
    Files.writeString(path, initial)
    Support.unsafeRun(ZIO.scoped {
      for {
        cache       <- jsonFile(path, Duration.fromSeconds(5))
        environment <- views(cache.source).environment
        _           <- ZIOAccess.keepFresh(cache)
        darkMode = environment.get[View[UIO, DarkMode[Resolved]]]
        _ <- ZIO.succeed(println(s"Edit $path to change the flags"))
        _ <- darkMode.attemptLoad.absolve
          .flatMap(flags => ZIO.succeed(println(s"dark mode: ${flags.darkMode}")))
          .repeat(zio.Schedule.spaced(Duration.fromSeconds(5)) && zio.Schedule.recurs(2))
      } yield ()
    }.catchAll(errors => ZIO.succeed(println(s"invalid flags: $errors"))))
  }

}
