/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import scala.concurrent.duration.DurationInt

import cats.effect.{ Deferred, IO, Ref }
import cats.effect.testkit.TestControl
import cats.effect.unsafe.implicits.global

import munit.FunSuite

import IOAccess.given

final class CatsEffectSuite extends FunSuite {

  test("state updates serialize while reads retain the previous value") {
    val result = (for {
      cell     <- IOAccess.state(0)
      entered  <- Deferred[IO, Unit]
      release  <- Deferred[IO, Unit]
      first    <- cell.modifyEffect(n => entered.complete(()) >> release.get.as((n, n + 1))).start
      _        <- entered.get
      second   <- cell.modifyEffect(n => IO.pure((n, n + 1))).start
      previous <- cell.get
      _        <- release.complete(())
      a        <- first.joinWithNever
      b        <- second.joinWithNever
      current  <- cell.get
    } yield (previous, a, b, current)).unsafeRunSync()
    assertEquals(result, (0, 0, 1, 2))
  }

  test("failed and cancelled state updates retain the old value and release the lock") {
    val problem = new IllegalStateException("update failed")
    val result  = (for {
      cell         <- IOAccess.state(7)
      failed       <- cell.modifyEffect[Int](_ => IO.raiseError(problem)).attempt
      afterFailure <- cell.get
      entered      <- Deferred[IO, Unit]
      pending      <- cell.modifyEffect[Int](_ => entered.complete(()) >> IO.never).start
      _            <- entered.get
      _            <- pending.cancel
      afterCancel  <- cell.get
      previous     <- cell.modifyEffect(n => IO.pure((n, n + 1)))
      current      <- cell.get
    } yield (failed, afterFailure, afterCancel, previous, current))
      .timeout(5.seconds)
      .unsafeRunSync()
    assertEquals(result, (Left(problem), 7, 7, 7, 8))
  }

  test("a raised read is Unavailable") {
    import TestModel.*
    val failing =
      IOAccess.source(TestModel)("down")(_ => IO.raiseError(new IllegalStateException("x")))
    val result =
      failing("port").load(int).run((source, key) => source.lookup(key)).unsafeRunSync()
    assert(result.isInstanceOf[LoadResult.Failed[?, ?]], result)
  }

  private val failure = new IllegalStateException("down")

  private val portCell = nativeModel.cell[Int]("port")

  trait Port[F[+_]] { def port: F[Int] }

  test("keepFresh refreshes as the policy decides, keeps the last good value, and stops") {
    val decide = RefreshPolicy[Int] { refresh =>
      if (refresh.read == Right(81)) Next.Stop else Next.After(java.time.Duration.ofMinutes(1))
    }.afterFailure(java.time.Duration.ofSeconds(10))
    val decided = new java.util.concurrent.ConcurrentLinkedQueue[(Either[String, Int], Int)]
    val policy  = RefreshPolicy[Int] { refresh =>
      decided.add(refresh.read.left.map(_.getMessage) -> refresh.failures)
      decide.next(refresh)
    }
    val program = for {
      script <- Ref.of[IO, List[Either[Throwable, Int]]](List(Right(80), Left(failure), Right(81)))
      cache  <- portCell.liveCache[IO](script.modify {
        case next :: rest => rest -> next
        case Nil          => Nil  -> Left(new IllegalStateException("exhausted"))
      })(policy)
      view = View.of(LoadPlan.of[Port](new Port[IOAccess.Loader] {
        def port = portCell.load(cache.source)
      }))
      observed <- Ref.of[IO, Vector[Int]](Vector.empty)
      outcome  <- IOAccess.keepFresh(cache, refresh => observed.update(_ :+ refresh.failures)).use {
        _ =>
          for {
            start  <- view.load
            _      <- IO.sleep(61.seconds)
            kept   <- view.load
            failed <- cache.status
            _      <- IO.sleep(10.seconds)
            status <- cache.status
            last   <- view.load
          } yield (
            (start.port, kept.port, last.port),
            (failed.failures, failed.lastSuccess.map(_.getEpochSecond)),
            status
          )
      }
      seen <- observed.get
    } yield (outcome, seen)
    val ((ports, failed, status), seen) = TestControl.executeEmbed(program).unsafeRunSync()
    assertEquals(ports, (80, 80, 81))
    assertEquals(failed, (1, Some(0L)))
    assertEquals(
      (status.failures, status.lastSuccess.map(_.getEpochSecond), status.stopped),
      (0, Some(70L), true)
    )
    assertEquals(seen, Vector(1, 0))
    import scala.jdk.CollectionConverters.*
    assertEquals(
      decided.asScala.toVector,
      Vector(Right(80) -> 0, Left("down") -> 1, Right(81) -> 0)
    )
  }

  test("a loop whose policy throws records the stop") {
    val program = for {
      cache <- portCell.liveCache[IO](IO.pure(Right(80)))(
        RefreshPolicy(_ => throw new IllegalStateException("bad policy"))
      )
      status <- IOAccess.keepFresh(cache).use(_ => IO.sleep(1.second) >> cache.status)
    } yield status
    val status = TestControl.executeEmbed(program).unsafeRunSync()
    assertEquals((status.failures, status.stopped), (0, true))
  }

  test("a loop released with its resource does not record a stop") {
    val program = for {
      cache <- portCell.liveCache[IO](IO.pure(Right(80)))(
        RefreshPolicy.every(java.time.Duration.ofMinutes(1))
      )
      during <- IOAccess.keepFresh(cache).use(_ => IO.sleep(90.seconds) >> cache.status)
      _      <- IO.sleep(5.minutes)
      after  <- cache.status
    } yield (during, after)
    val (during, after) = TestControl.executeEmbed(program).unsafeRunSync()
    assertEquals(during.lastAttempt.getEpochSecond, 60L)
    assertEquals((after.lastAttempt.getEpochSecond, after.stopped), (60L, false))
  }

}
