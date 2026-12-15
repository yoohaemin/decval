/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.time.Instant

import scala.concurrent.duration.{ FiniteDuration, NANOSECONDS }

import cats.effect.{ Async, Resource }
import cats.effect.std.AtomicCell
import cats.syntax.all.*

/**
 * The cats-effect implementation of the effect primitives, and the loop that keeps a live cache
 * fresh, for any `F` with `Async`: `IOAccess` is the one for `IO`. It does not depend on Fetch.
 */
class CatsEffectAccess[F[+_]](using F: Async[F]) extends RuntimeAccess[F] {

  override def pure[A](value: A): F[A] = F.pure(value)

  override def map[A, B](fa: F[A])(f: A => B): F[B] = F.map(fa)(f)

  override def flatMap[A, B](fa: F[A])(f: A => F[B]): F[B] = F.flatMap(fa)(f)

  override def now: F[Instant] = F.realTimeInstant

  // Cancellation is not an error in cats-effect, so `attempt` leaves it to propagate.
  override def attempt[A](effect: => F[A]): F[Either[Throwable, A]] = F.defer(effect).attempt

  override def state[A](initial: A): F[AtomicState[F, A]] =
    AtomicCell[F]
      .of(initial)
      .map(cell =>
        new AtomicState[F, A] {
          def get = cell.get

          def modifyEffect[B](f: A => F[(B, A)]) = cell.evalModify(a => f(a).map(_.swap))
        }
      )

  /**
   * A source of `model`'s values whose read raises in `F`: errors become `Unavailable`.
   */
  def source(model: ValueModel)(label: String)(
    read: Vector[String] => F[Map[String, SourceValue[model.Value]]]
  ): model.Source[F] =
    model.source[F](label)(keys => F.defer(read(keys)).attempt)

  /**
   * Runs `cache`'s loop on a background fiber until the resource is released: asks the policy with
   * the construction read, then sleeps, refreshes and asks again; on `Stop` it records the stop.
   * `observe` sees every refresh after the cache has recorded it, for logging or metrics. A read
   * can hold secrets: log its outcome, not its value.
   */
  def keepFresh(
    cache: LiveCache[F, Any],
    observe: SourceRefresh[Any] => F[Unit]
  ): Resource[F, Unit] = {
    def loop(refresh: SourceRefresh[cache.Batch]): F[Unit] =
      cache.policy.next(refresh) match {
        case Next.Stop         => cache.stop
        case Next.After(delay) =>
          F.sleep(FiniteDuration(delay.toNanos, NANOSECONDS)) >>
            cache.refresh.flatTap(observe).flatMap(loop)
      }
    // A policy that throws ends the loop; the stop is recorded rather than lost with the fiber.
    F.background(F.defer(loop(cache.first)).onError(_ => cache.stop)).void
  }

  /**
   * `keepFresh(cache, observe)` observing nothing.
   */
  def keepFresh(cache: LiveCache[F, Any]): Resource[F, Unit] = keepFresh(cache, _ => F.unit)

}

/**
 * The access for `cats.effect.IO`, ready to use.
 */
object IOAccess extends CatsEffectAccess[cats.effect.IO]
