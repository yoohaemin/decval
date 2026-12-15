/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.time.Instant

/**
 * Mutable state an access provides: a cell read without blocking and updated atomically with
 * serialized effects.
 */
trait AtomicState[F[+_], A] {

  /**
   * The current value; never blocks on an in-flight `modifyEffect`.
   */
  def get: F[A]

  /**
   * Serializes with every update; `get` keeps returning the previous value until `f` completes.
   */
  def modifyEffect[B](f: A => F[(B, A)]): F[B]

}

/**
 * How an effect `F` executes a plan written in `Q`, such as a ZQuery plan run as ZIO.
 */
trait QueryRunner[F[+_], Q[+_]] extends Access[Q] {

  /**
   * The query program composed by this access.
   */
  type Query[+A] = Q[A]

  /**
   * The effect in which queries run.
   */
  type Effect[+A] = F[A]

  /**
   * Executes a composed query in `F`.
   */
  def run[A](query: Q[A]): F[A]

}

/**
 * Query runners available without an adapter import.
 */
object QueryRunner {

  /**
   * Runs a plain plan directly each time the view is read.
   */
  given QueryRunner[Resolved, Resolved] = DirectAccess

}

/**
 * The effect primitives the live cache and the in-memory store need, on top of `Access`: failure
 * observation, a clock, and atomic state. Implemented by the effect modules; no scheduler is
 * started here.
 */
abstract class RuntimeAccess[F[+_]] extends QueryRunner[F, F] {

  final override def run[A](query: F[A]): F[A] = query

  /**
   * Observe failures/defects; cancellation must propagate without being converted into a value.
   */
  def attempt[A](effect: => F[A]): F[Either[Throwable, A]]

  /**
   * The clock: a cache's freshness and status, a store's revision times.
   */
  def now: F[Instant]

  /**
   * Allocates a state cell.
   */
  def state[A](initial: A): F[AtomicState[F, A]]

}
