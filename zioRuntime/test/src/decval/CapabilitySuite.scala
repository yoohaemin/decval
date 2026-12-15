/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import zio.*
import java.time.Instant
import munit.FunSuite

object StoreModel extends JsonModel with Storage with ZIODecoders

final class CapabilitySuite extends FunSuite {

  private val engine = ZIOAccess

  import engine.given

  private def run[E, A](effect: ZIO[Any, E, A]): A =
    Unsafe.unsafe(implicit unsafe => Runtime.default.unsafe.run(effect).getOrThrowFiberFailure())

  test("state updates serialize without blocking reads") {
    val result = run {
      (for {
        cell     <- engine.state(0)
        entered  <- Promise.make[Nothing, Unit]
        release  <- Promise.make[Nothing, Unit]
        first    <- cell.modifyEffect(n => entered.succeed(()) *> release.await.as((n, n + 1))).fork
        _        <- entered.await
        second   <- cell.modifyEffect(n => ZIO.succeed((n, n + 1))).fork
        previous <- cell.get
        _        <- release.succeed(())
        a        <- first.join
        b        <- second.join
        current  <- cell.get
      } yield (previous, a, b, current)).timeoutFail(new Exception("state timed out"))(5.seconds)
    }
    assertEquals(result, (0, 0, 1, 2))
  }

  test("defected and interrupted state updates retain the old value and release the lock") {
    val problem = new IllegalStateException("update failed")
    val result  = run {
      (for {
        cell         <- engine.state(7)
        failed       <- engine.attempt(cell.modifyEffect[Int](_ => ZIO.die(problem)))
        afterFailure <- cell.get
        entered      <- Promise.make[Nothing, Unit]
        pending      <- cell.modifyEffect[Int](_ => entered.succeed(()) *> ZIO.never).fork
        _            <- entered.await
        _            <- pending.interrupt
        afterCancel  <- cell.get
        previous     <- cell.modifyEffect(n => ZIO.succeed((n, n + 1)))
        current      <- cell.get
      } yield (failed, afterFailure, afterCancel, previous, current))
        .timeoutFail(new Exception("state timed out"))(5.seconds)
    }
    assertEquals(result, (Left(problem), 7, 7, 7, 8))
  }

  test("generic in-memory storage has atomic concurrent batch writes on ZIO") {
    import StoreModel.*
    val result = run {
      for {
        store <- InMemoryVersionedStore.make(engine)
        change = ChangeContext("operator", None)
        a = Vector("a", "z").map(key => StoreUpdate(key, NumberValue(1), ExpectedRevision.Absent))
        b = Vector("z", "a").map(key => StoreUpdate(key, NumberValue(2), ExpectedRevision.Absent))
        outcomes <- store.setAll(a, change).zipPar(store.setAll(b, change))
        current  <- store.current(Vector("a", "z"))
        history  <- store.history("a")
      } yield (outcomes, current, history)
    }
    assertEquals(Vector(result._1._1, result._1._2).count(_.isRight), 1)
    assertEquals(result._2.toOption.get.values.map(_.value).toSet.size, 1)
    assertEquals(result._3.toOption.get.size, 1)
  }

  test("in-memory store revisions are stamped in commit order under concurrent writers") {
    import StoreModel.*
    val result = run {
      for {
        sampled <- Promise.make[Nothing, Unit]
        gate    <- Promise.make[Nothing, Unit]
        reads   <- Ref.make(0L)
        // The first clock read stalls after sampling, until the second writer has had its chance.
        clock = new ZIOAccess[Any] {
          override def now =
            reads.updateAndGet(_ + 1).flatMap { read =>
              (sampled.succeed(()) *> gate.await).when(read == 1).as(Instant.ofEpochSecond(read))
            }
        }
        store <- InMemoryVersionedStore.make(clock)
        change = ChangeContext("operator", None)
        first  <- store.set("a", NumberValue(1), ExpectedRevision.Absent, change).fork
        _      <- sampled.await
        second <- store.set("b", NumberValue(2), ExpectedRevision.Absent, change).fork
        _      <- second.join.timeout(200.millis)
        _      <- gate.succeed(())
        _      <- first.join
        _      <- second.join
        a      <- store.history("a")
        b      <- store.history("b")
      } yield (a.toOption.get ++ b.toOption.get).sortBy(_.revision).map(_.changedAt)
    }
    assertEquals(result.size, 2)
    assert(result(0).isBefore(result(1)), result)
  }

  test("ZIODuration alone fits a flat model, which has no arrays") {
    object durations extends FlatModel with ZIODuration
    assertEquals(
      durations.duration.decode(durations.StringValue("2 seconds")),
      Right(Duration.fromSeconds(2))
    )
    val errors = compileErrors("object chunks extends FlatModel with ZIOChunk")
    assert(errors.contains("does not conform to self type decval.Arrays"), errors)
  }

  test("the ZIO codec block decodes chunks and durations in the model it is mixed into") {
    import StoreModel.*
    assertEquals(
      chunk(int).decode(ArrayValue(Vector(NumberValue(1), NumberValue(2)))),
      Right(Chunk(1, 2))
    )
    assertEquals(duration.decode(StringValue("1 minute")), Right(Duration.fromSeconds(60)))
    assertEquals(duration.decode(StringValue("PT2S")), Right(Duration.fromSeconds(2)))
    Vector("Inf", " +Inf", "PlusInf", "Duration.Inf", " Duration.Inf ").foreach { text =>
      assertEquals(duration.decode(StringValue(text)), Right(Duration.Infinity), text)
    }
    // Not durations, negative or undefined, or beyond ZIO's range rather than a spelled infinity.
    Vector(
      "soon",
      "-Inf",
      "MinusInf",
      "Duration.Undefined",
      "1e400 seconds",
      "1e308 days",
      "P1000000000D",
      "-P1000000000D",
      "PT2562047H47M16.854775808S"
    ).foreach { text =>
      assertEquals(
        duration.decode(StringValue(text)),
        Left(DecodeError.Invalid("string is not a valid duration")),
        text
      )
    }
    assertEquals(
      duration.decode(NumberValue(1)),
      Left(DecodeError.Expected("string", "number"))
    )
  }

}
