/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import zio.*

/**
 * ZIO implementation of the effect primitives, and the loop that keeps a live cache fresh. It does
 * not depend on ZQuery.
 */
class ZIOAccess[R] extends RuntimeAccess[[A] =>> ZIO[R, Nothing, A]] {

  override def pure[A](value: A): Effect[A] = ZIO.succeed(value)

  override def map[A, B](fa: Effect[A])(f: A => B): Effect[B] = fa.map(f)

  override def flatMap[A, B](fa: Effect[A])(f: A => Effect[B]): Effect[B] = fa.flatMap(f)

  override def now = Clock.instant

  override def attempt[A](effect: => Effect[A]): Effect[Either[Throwable, A]] =
    ZIO
      .suspendSucceed(effect.map(Right(_)))
      .catchAllCause(cause =>
        if (cause.isInterrupted) ZIO.refailCause(cause) else ZIO.succeed(Left(cause.squash))
      )

  override def state[A](initial: A): Effect[AtomicState[Effect, A]] =
    Ref.Synchronized
      .make(initial)
      .map(ref =>
        new AtomicState[Effect, A] {
          def get = ref.get

          def modifyEffect[B](f: A => Effect[(B, A)]) = ref.modifyZIO(f)
        }
      )

  /**
   * A source of `model`'s values whose read fails in the error channel: failures become
   * `Unavailable`, defects stay defects.
   */
  def source(model: ValueModel)(label: String)(
    read: Vector[String] => ZIO[R, Throwable, Map[String, SourceValue[model.Value]]]
  ): model.Source[Effect] =
    model.source[Effect](label)(keys => read(keys).either)

  /**
   * Runs `cache`'s loop until the scope closes: asks the policy with the construction read, then
   * sleeps, refreshes and asks again; on `Stop` it records the stop. `observe` sees every refresh
   * after the cache has recorded it, for logging or metrics; what it returns does not change the
   * policy's decision. A read can hold secrets: log its outcome, not its value.
   */
  def keepFresh(
    cache: LiveCache[Effect, Any],
    observe: SourceRefresh[Any] => ZIO[R, Nothing, Any]
  ): ZIO[R & Scope, Nothing, Unit] = {
    def loop(refresh: SourceRefresh[cache.Batch]): Effect[Unit] =
      cache.policy.next(refresh) match {
        case Next.Stop         => cache.stop
        case Next.After(delay) =>
          ZIO.sleep(delay) *> cache.refresh.tap(observe).flatMap(loop)
      }
    // A policy that throws ends the loop; the stop is recorded rather than lost with the fiber.
    ZIO
      .suspendSucceed(loop(cache.first))
      .onError(cause => cache.stop.unless(cause.isInterruptedOnly))
      .forkScoped
      .unit
  }

  /**
   * `keepFresh(cache, observe)` observing nothing.
   */
  def keepFresh(cache: LiveCache[Effect, Any]): ZIO[R & Scope, Nothing, Unit] =
    keepFresh(cache, _ => ZIO.unit)

}

/**
 * The access for `ZIO[Any, Nothing, A]`, ready to use.
 */
object ZIOAccess extends ZIOAccess[Any] {

  /**
   * The views of an aggregate shape `C` from one blueprint implementing `C[Load[F, E]]`: a reader
   * of type `View[UIO, V[Resolved]]` for `C` and for every shape `C` extends, each built from `V`'s
   * members only, so a load reads only the sources its shape needs. Add checks with `validate` and
   * get the readers, after the startup check, from `environment`. The result's type names every
   * view.
   */
  transparent inline def views[C[_[+_]]](inline blueprint: Any): Views[C, ?] =
    ${ ViewsMacros.viewsImpl[C]('blueprint) }

}
