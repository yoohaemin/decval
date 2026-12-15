/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import cats.data.NonEmptyList
import cats.effect.{ Async, IO }
import cats.effect.kernel.GenConcurrent
import fetch.{ fetchM, Data, DataSource, Fetch }

/**
 * A Fetch program in `F`, as a Decval effect. Fetch declares its result invariant, which Decval's
 * covariant effects cannot accept, so the program is held with its result erased; a program only
 * produces values, so reading it back at the declared type is sound.
 */
final class FetchQuery[F[_], +A] private[decval] (private[decval] val program: Fetch[F, Any]) {

  /**
   * The Fetch program, to run or combine with other Fetch code.
   */
  def toFetch[B >: A]: Fetch[F, B] = program.asInstanceOf[Fetch[F, B]]

}

/**
 * The batching access for cats-effect, over Fetch: direct loads read every key read in one step
 * with one `read` per source, and a key read twice in a plan is fetched once. `FetchAccess` is the
 * one for `IO`.
 */
class FetchAccess[F[+_]](using F: Async[F]) extends QueryRunner[F, [A] =>> FetchQuery[F, A]] {

  private def query[A](program: Fetch[F, A]): Query[A] =
    new FetchQuery[F, A](program.asInstanceOf[Fetch[F, Any]])

  /**
   * Runs a query plan in `F`.
   */
  override def run[A](plan: Query[A]): F[A] = Fetch.run[F](plan.toFetch)

  override def pure[A](value: A): Query[A] = query(Fetch.pure[F, A](value))

  override def map[A, B](fa: Query[A])(f: A => B): Query[B] = query(fetchM[F].map(fa.toFetch[A])(f))

  override def flatMap[A, B](fa: Query[A])(f: A => Query[B]): Query[B] =
    query(fetchM[F].flatMap(fa.toFetch[A])(a => f(a).toFetch[B]))

  /**
   * Independent reads are batched: one request per source for all keys read in the same step.
   */
  override def traverse[A, B](values: Vector[A])(f: A => Query[B]): Query[Vector[B]] =
    if (values.isEmpty) pure(Vector.empty)
    else query(fetchM[F].map(Fetch.batchAll(values.map(value => f(value).toFetch[B])*))(_.toVector))

  /**
   * A batching source of `model`'s values whose read raises in `F`: errors become `Unavailable`.
   * Each source is its own Fetch data source, so equal labels never share cached reads.
   */
  def source(model: ValueModel)(label: String)(
    batch: Vector[String] => F[Map[String, SourceValue[model.Value]]]
  ): model.Source[Query] = {
    type Result = Either[Throwable, Option[SourceValue[model.Value]]]
    val attempt: Vector[String] => F[Either[Throwable, Map[String, SourceValue[model.Value]]]] =
      keys => F.attempt(F.defer(batch(keys)))
    val reads = new DataSource[F, String, Result] {
      val data: Data[String, Result] = new Data[String, Result] {
        def name = s"decval:$label"
        override val identity: Data.Identity = FetchAccess.nextIdentity()
      }
      val CF: GenConcurrent[F, Throwable] = F
      def fetch(key: String): F[Option[Result]] =
        F.map(attempt(Vector(key)))(result => Some(result.map(_.get(key))))
      override def batch(keys: NonEmptyList[String]): F[Map[String, Result]] =
        F.map(attempt(keys.toList.distinct.toVector))(result =>
          keys.toList.map(key => key -> result.map(_.get(key))).toMap
        )
    }
    new model.Source[Query](label) {
      def read(keys: Vector[String]) = query(
        Fetch.liftF[F, Either[Throwable, Map[String, SourceValue[model.Value]]]](attempt(keys))
      )
      override protected[decval] def lookup(key: String)(using Access[Query]): Query[Result] =
        query(Fetch[F, String, Result](key, reads))
    }
  }

}

/**
 * The batching access for `cats.effect.IO`, ready to use.
 */
object FetchAccess extends FetchAccess[IO] {
  // Fetch groups requests solely by this Int. Share the sequence across adapters and fail
  // on exhaustion so a wrapped counter cannot route a request to another source.
  private val identities = new java.util.concurrent.atomic.AtomicInteger(Int.MinValue)
  private def nextIdentity(): Int = identities.getAndUpdate(i => Math.incrementExact(i))
}
