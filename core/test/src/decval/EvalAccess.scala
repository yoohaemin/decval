/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.time.Instant
import scala.util.control.NonFatal

/**
 * Synchronous test interpreter: deliberately has no dependency on an effect library.
 */
object EvalAccess extends RuntimeAccess[[A] =>> () => A] {

  def pure[A](value: A): Effect[A] = () => value

  def map[A, B](fa: Effect[A])(f: A => B): Effect[B] = () => f(fa())

  def flatMap[A, B](fa: Effect[A])(f: A => Effect[B]): Effect[B] = () => f(fa())()

  def attempt[A](effect: => Effect[A]): Effect[Either[Throwable, A]] = () =>
    try Right(effect())
    catch { case NonFatal(cause) => Left(cause) }

  def now: Effect[Instant] = () => Instant.now()

  def state[A](initial: A): Effect[AtomicState[Effect, A]] = () =>
    new AtomicState[Effect, A] {
      private var value                                      = initial
      def get: Effect[A]                                     = () => synchronized(value)
      def modifyEffect[B](f: A => Effect[(B, A)]): Effect[B] = () =>
        EvalAccess.synchronized {
          val (result, next) = f(get())()
          synchronized { value = next }
          result
        }
    }

  /**
   * A custom loader with fixed declarations whose `result` is evaluated on every run.
   */
  def fixedLoader[A, E](
    declared: SourceDeclaration*
  )(result: => LoadResult[E, A]): decval.Loader[Effect, E, A, Boolean] =
    new decval.Loader[Effect, E, A, Boolean] {
      val declarations = declared.toVector
      val dependencies = Vector.empty
      def run(read: SourceReader[Effect])(using Access[Effect]): Effect[LoadResult[E, A]] = () =>
        result
    }

}
