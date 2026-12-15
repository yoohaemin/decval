/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite
import zio.*
import zio.test.{ testEnvironment, TestClock }

final class CacheSuite extends FunSuite {

  import ZIOAccess.given

  object file extends JsonModel

  private val failure = new IllegalStateException("down")

  /**
   * Runs `effect` against ZIO's test clock, which the caches read and `keepFresh` sleeps on.
   */
  private def run[E, A](effect: ZIO[Scope, E, A]): A =
    Unsafe.unsafe(implicit unsafe =>
      Runtime.default.unsafe
        .run(ZIO.scoped(effect).provideLayer(testEnvironment))
        .getOrThrowFiberFailure()
    )

  /**
   * A source of `values` that records each batch it is asked for and fails while `down` is set.
   */
  private final class Counted(
    val values: Ref[Map[String, Int]],
    val down: Ref[Boolean],
    val batches: Ref[Vector[Vector[String]]]
  ) {

    val source: file.Source[UIO] = file.source[UIO]("counted") { keys =>
      batches.update(_ :+ keys) *> down.get.flatMap {
        case true  => ZIO.succeed(Left(failure))
        case false =>
          values.get.map(current =>
            Right(
              keys
                .flatMap(key => current.get(key).map(v => key -> SourceValue(file.NumberValue(v))))
                .toMap
            )
          )
      }
    }

  }

  private def counted(values: (String, Int)*) =
    for {
      current <- Ref.make(values.toMap)
      down    <- Ref.make(false)
      batches <- Ref.make(Vector.empty[Vector[String]])
    } yield new Counted(current, down, batches)

  private def numbers(
    read: Either[Throwable, Map[String, SourceValue[file.Value]]]
  ): Either[Throwable, Map[String, Int]] =
    read.map(
      _.view
        .mapValues(_.value match {
          case file.NumberValue(value) => value.toInt
          case other                   => fail(s"not a number: $other")
        })
        .toMap
    )

  test("zipWith pins a live cache across a refresh between its inputs") {
    trait Combined[G[+_]] { def pair: G[(Int, Int)] }
    val result = run(for {
      raw   <- counted("a" -> 1, "b" -> 1)
      cache <- raw.source.liveCache(Vector("a", "b"), RefreshPolicy.every(1.minute))
      gate = file.source[UIO]("gate")(_ =>
        raw.values.set(Map("a" -> 2, "b" -> 2)) *> cache.refresh.as(Right(Map.empty))
      )
      left  = cache.source("a").load(file.int)
      right = gate("b").load(file.int).orElse(cache.source("b").load(file.int))
      plan  = LoadPlan.of[Combined](new Combined[ZIOAccess.Loader] {
        def pair = left.zipWith(right)((_, _))
      })
      effect = View.of(plan).load
      first  <- effect
      second <- effect
    } yield (first.pair, second.pair))
    assertEquals(result, ((1, 1), (2, 2)))
  }

  test("a live cache serves its keys from memory and other keys from the source") {
    val (served, batches) = run(for {
      underlying <- counted("a" -> 1, "b" -> 2)
      cache      <- underlying.source.liveCache(Vector("a"), RefreshPolicy(_ => Next.Stop))
      _          <- underlying.values.set(Map("a" -> 10, "b" -> 20))
      served     <- cache.source.read(Vector("a", "b"))
      batches    <- underlying.batches.get
    } yield (numbers(served), batches))
    assertEquals(served, Right(Map("a" -> 1, "b" -> 20)))
    assertEquals(batches, Vector(Vector("a"), Vector("b")))
  }

  test(
    "a full snapshot from a passthrough read cannot replace cached values or fill cached misses"
  ) {
    val (mixed, passthrough, cached) = run(for {
      values <- Ref.make(Map("a" -> 1, "b" -> 2, "extra" -> 3))
      raw = file.source[UIO]("snapshot") { _ =>
        values.get.map(snapshot =>
          Right(snapshot.view.mapValues(v => SourceValue(file.NumberValue(v))).toMap)
        )
      }
      cache <- raw.liveCache(Vector("a", "missing", "extra"), RefreshPolicy(_ => Next.Stop))
      _     <- values.set(Map("a" -> 10, "b" -> 20, "extra" -> 30, "missing" -> 40, "other" -> 50))
      mixed <- cache.source.read(Vector("a", "missing", "b"))
      passthrough <- cache.source.read(Vector("b"))
      cached      <- cache.source.read(Vector("a", "missing"))
    } yield (numbers(mixed), numbers(passthrough), numbers(cached)))
    assertEquals(mixed, Right(Map("a" -> 1, "b" -> 20)))
    assertEquals(passthrough, Right(Map("b" -> 20)))
    assertEquals(cached, Right(Map("a" -> 1)))
  }

  test("a live cache whose construction read failed serves the failure until a refresh succeeds") {
    val (first, before, status, refreshed, after) = run(
      for {
        underlying <- counted("a" -> 1)
        _          <- underlying.down.set(true)
        cache      <- underlying.source.liveCache(Vector("a"), RefreshPolicy(_ => Next.Stop))
        before     <- cache.source.read(Vector("a"))
        status     <- cache.status
        _          <- TestClock.adjust(1.minute)
        failed     <- cache.refresh
        _          <- underlying.down.set(false)
        refreshed  <- cache.refresh
        after      <- cache.source.read(Vector("a"))
        final_     <- cache.status
      } yield (
        cache.first,
        (numbers(before), failed.failures),
        status,
        (refreshed.failures, final_.failures, final_.lastSuccess.map(_.getEpochSecond)),
        numbers(after)
      )
    )
    assertEquals((first.failures, first.read), (1, Left(failure)))
    assertEquals(before, (Left(failure), 2))
    assertEquals(
      (status.label, status.lastSuccess, status.failures, status.stopped),
      ("counted", None, 1, false)
    )
    assertEquals(refreshed, (0, 0, Some(60L)))
    assertEquals(after, Right(Map("a" -> 1)))
  }

  private val portCell = nativeModel.cell[Int]("port")

  // Waits until the loop sleeps, so a clock adjustment counts from where it began to sleep.
  private val asleep = TestClock.sleeps.repeatUntil(_.nonEmpty)

  trait Port[F[+_]] { def port: F[Int] }

  test("keepFresh refreshes as the policy decides, keeps the last good value, and stops") {
    val decided = new java.util.concurrent.ConcurrentLinkedQueue[(Either[String, Int], Int)]
    val decide  = RefreshPolicy[Int] { refresh =>
      if (refresh.read == Right(81)) Next.Stop else Next.After(java.time.Duration.ofMinutes(1))
    }.afterFailure(java.time.Duration.ofSeconds(10))
    val policy = RefreshPolicy[Int] { refresh =>
      decided.add(refresh.read.left.map(_.getMessage) -> refresh.failures)
      decide.next(refresh)
    }
    val (served, observed, status) = run(
      for {
        script <- Ref.make(List(Right(80), Left(failure), Right(81)))
        read = script.modify {
          case next :: rest => next                                         -> rest
          case Nil          => Left(new IllegalStateException("exhausted")) -> Nil
        }
        cache <- portCell.liveCache[UIO](read)(policy)
        view = View.of(LoadPlan.of[Port](new Port[ZIOAccess.Loader] {
          def port = portCell.load(cache.source)
        }))
        observed <- Ref.make(Vector.empty[Int])
        _        <- ZIOAccess.keepFresh(cache, refresh => observed.update(_ :+ refresh.failures))
        start    <- view.load
        _        <- asleep
        _        <- TestClock.adjust(1.minute)
        _        <- observed.get.repeatUntil(_.size == 1)
        kept     <- view.load
        failed   <- cache.status
        _        <- asleep
        _        <- TestClock.adjust(9.seconds)
        early    <- observed.get
        _        <- TestClock.adjust(1.second)
        status   <- cache.status.repeatUntil(_.stopped)
        last     <- view.load
        seen     <- observed.get
      } yield (
        (
          start.port,
          kept.port,
          last.port,
          failed.failures,
          failed.lastSuccess.map(_.getEpochSecond)
        ),
        (early, seen),
        status
      )
    )
    import scala.jdk.CollectionConverters.*
    assertEquals(
      decided.asScala.toVector,
      Vector(Right(80) -> 0, Left("down") -> 1, Right(81) -> 0)
    )
    assertEquals(served, (80, 80, 81, 1, Some(0L)))
    assertEquals(observed, (Vector(1), Vector(1, 0)))
    assertEquals(
      (
        status.failures,
        status.lastSuccess.map(_.getEpochSecond),
        status.lastAttempt.getEpochSecond
      ),
      (0, Some(70L), 70L)
    )
  }

  test("a loop whose policy throws records the stop") {
    val status = run(for {
      cache <- portCell.liveCache[UIO](ZIO.succeed(Right(80)))(
        RefreshPolicy(_ => throw new IllegalStateException("bad policy"))
      )
      _      <- ZIOAccess.keepFresh(cache)
      status <- cache.status.repeatUntil(_.stopped)
    } yield status)
    assertEquals((status.failures, status.stopped), (0, true))
  }

  test("a loop interrupted with its scope does not record a stop") {
    val status = run(for {
      cache <- portCell.liveCache[UIO](ZIO.succeed(Right(80)))(
        RefreshPolicy.every(java.time.Duration.ofMinutes(1))
      )
      _      <- ZIO.scoped(ZIOAccess.keepFresh(cache) *> ZIO.yieldNow)
      _      <- TestClock.adjust(5.minutes)
      status <- cache.status
    } yield status)
    assertEquals((status.lastAttempt.getEpochSecond, status.stopped), (0L, false))
  }

  test("typed cell caches keep the model's source type and read through a reloadable view") {
    val reloaded = run(for {
      value <- Ref.make(81)
      read = value.get.map(Right(_))
      cache <- portCell.liveCache[UIO](read)(RefreshPolicy(_ => Next.Stop))
      live: nativeModel.Source[UIO] = cache.source
      reloadable                    = ReloadableView(
        View.of(LoadPlan.of[Port](new Port[ZIOAccess.Loader] { def port = portCell.load(live) })),
        cache.refresh
      ).map(_.port)
      _        <- value.set(82)
      stale    <- reloadable.load
      reloaded <- reloadable.reload
    } yield (stale, reloaded))
    assertEquals(reloaded, (81, 82))
  }

  trait Pair[G[+_]] { def a: G[Int]; def b: G[Int] }

  test("one load pins a live cache across a refresh between fields") {
    val result = run(for {
      raw   <- counted("a" -> 1, "b" -> 1)
      cache <- raw.source.liveCache(Vector("a", "b"), RefreshPolicy.every(1.minute))
      gate = file.source[UIO]("gate")(_ =>
        raw.values.set(Map("a" -> 2, "b" -> 2)) *> cache.refresh.as(Right(Map.empty))
      )
      view = View.of(LoadPlan.of[Pair](new Pair[ZIOAccess.Loader] {
        def a = cache.source("a").load(file.int)
        def b = gate("b").load(file.int).orElse(cache.source("b").load(file.int))
      }))
      effect = view.load
      first  <- effect
      second <- effect
    } yield (first.a, first.b, second.a, second.b))
    assertEquals(result, (1, 1, 2, 2))
  }

  test("invalid candidates never replace accepted cell values") {
    run(for {
      value <- Ref.make(-1)
      cache <- portCell.validatedLiveCache[UIO](value.get.map(Right(_)))(
        RefreshPolicy.every(1.minute)
      )(v => Vector("sentinel").filter(_ => v < 0))
      _ = assertEquals(cache.first.failures, 1)
      _        <- value.set(80) *> cache.refresh
      before   <- cache.status
      _        <- TestClock.adjust(1.minute) *> value.set(-2)
      rejected <- cache.refresh
      after    <- cache.status
      actual   <- cache.source.read(Vector("port"))
      _ = assertEquals(
        rejected.read.left.map(_.getMessage),
        Left("the load was rejected: LoadErrors(validation failure)")
      )
      _ = assertEquals(
        after,
        before.copy(lastAttempt = before.lastAttempt.plusSeconds(60), failures = 1)
      )
      _ = assertEquals(
        actual,
        Right(
          Map("port" -> SourceValue[nativeModel.Value](nativeModel.NativeValue(portCell.kind, 80)))
        )
      )
      recovered <- value.set(81) *> cache.refresh
    } yield assertEquals(recovered.failures, 0))
  }

  test("cancelling a refresh leaves the published state and failure count intact") {
    run(for {
      entered <- Promise.make[Nothing, Unit]
      calls   <- Ref.make(0)
      read = calls.updateAndGet(_ + 1).flatMap {
        case 2 => entered.succeed(()) *> ZIO.never
        case n => ZIO.succeed(Right(n))
      }
      cache  <- portCell.liveCache[UIO](read)(RefreshPolicy.every(1.minute))
      before <- cache.status
      fiber  <- cache.refresh.fork
      _      <- entered.await *> fiber.interrupt
      after  <- cache.status
      saved  <- cache.source.read(Vector("port"))
      _      <- cache.refresh
      next   <- cache.source.read(Vector("port"))
    } yield {
      assertEquals(before, after)
      assertEquals(
        saved,
        Right(
          Map("port" -> SourceValue[nativeModel.Value](nativeModel.NativeValue(portCell.kind, 1)))
        )
      )
      assertEquals(
        next,
        Right(
          Map("port" -> SourceValue[nativeModel.Value](nativeModel.NativeValue(portCell.kind, 3)))
        )
      )
    })
  }

}
