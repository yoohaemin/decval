/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * Evidence that `F` can access sources.
 */
trait Access[F[+_]] {

  /**
   * This interpreter in implicit scope, including its query runner when present: import `given`.
   */
  given access: this.type = this

  /**
   * This access's loader: `import ZIOAccess.{ Loader, given }` and then `new Flags[Loader]` gives
   * every field a loader in `F` that fails with `FieldLoadError`, so members need no annotation,
   * and a member annotated `Loader[Int]` says only what it loads.
   */
  type Loader[+A] = decval.Loader[F, FieldLoadError, A, Boolean]

  /**
   * Lifts a value; no effect runs.
   */
  def pure[A](a: A): F[A]

  /**
   * Sequences a dependent step: the continuation sees the first result. Batching accesses cannot
   * merge reads across it, so loaders use it only where order matters, such as a fallback.
   */
  def flatMap[A, B](fa: F[A])(f: A => F[B]): F[B]

  /**
   * Transforms a result without a further effect. Implement it directly; a batching access treats
   * it as cheaper than `flatMap`.
   */
  def map[A, B](fa: F[A])(f: A => B): F[B]

  /**
   * Override for batching or parallelism. Return one result per input in input order, even when
   * reads finish out of order.
   */
  def traverse[A, B](values: Vector[A])(f: A => F[B]): F[Vector[B]] =
    values.foldLeft(pure(Vector.empty[B]))((acc, value) =>
      flatMap(acc)(done => map(f(value))(done :+ _))
    )

}

/**
 * The default accesses: plain values through `DirectAccess`.
 */
object Access {

  /**
   * Plain values are always accessible.
   */
  given Access[Resolved] = DirectAccess

}

/**
 * The access for plain values: reads happen immediately; `DirectAccess.Loader` is its loader.
 */
object DirectAccess extends QueryRunner[Resolved, Resolved] {

  override def run[A](query: A): A = query

  override def pure[A](a: A): A = a

  override def map[A, B](fa: A)(f: A => B): B = f(fa)

  override def flatMap[A, B](fa: A)(f: A => B): B = f(fa)

}

/**
 * The identity effect: a value stands for itself, so reads happen immediately.
 */
type Resolved[+A] = A
