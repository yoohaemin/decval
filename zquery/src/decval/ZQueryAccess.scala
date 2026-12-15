/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import zio.*
import zio.query.*

/**
 * Optional batching interpreter. Applications supply the source acquisition functions.
 */
class ZQueryAccess[R]
    extends QueryRunner[[A] =>> ZIO[R, Nothing, A], [A] =>> ZQuery[R, Nothing, A]] {

  /**
   * Runs a query plan as ZIO.
   */
  override def run[A](query: Query[A]): Effect[A] = query.run

  override def pure[A](a: A): Query[A] = ZQuery.succeed(a)

  override def map[A, B](fa: Query[A])(f: A => B): Query[B] = fa.map(f)

  override def flatMap[A, B](fa: Query[A])(f: A => Query[B]) = fa.flatMap(f)

  /**
   * Independent reads are batched: one request per source for all keys read in the same step.
   */
  override def traverse[A, B](values: Vector[A])(f: A => Query[B]): Query[Vector[B]] =
    ZQuery.foreachBatched(values)(f)

  /**
   * Allocate one source per independent batch reader. Reuse the resulting source across fields so
   * ZQuery can batch and deduplicate their reads.
   */
  def source(model: ValueModel)(label: String)(
    batch: Vector[String] => ZIO[R, Throwable, Map[String, SourceValue[model.Value]]]
  ): UIO[model.Source[Query]] =
    Random.nextUUID.map { id =>
      new model.Source[Query](label) {
        // Nested in its source, so equal keys of two sources are unequal requests and share no
        // cached data; the unique name keeps the batches apart.
        private final case class SourceRead(key: String)
            extends Request[Nothing, Either[Throwable, Option[SourceValue[model.Value]]]]
        private val reads = DataSource.fromFunctionBatchedZIO(
          s"decval:${this.label}:$id"
        ) { (requests: Chunk[SourceRead]) =>
          batch(requests.map(_.key).distinct.toVector).either
            .map(result => requests.map(request => result.map(_.get(request.key))))
        }
        def read(keys: Vector[String]) = ZQuery.fromZIO(batch(keys).either)
        override protected[decval] def lookup(key: String)(using
          Access[Query]
        ): Query[Either[Throwable, Option[SourceValue[model.Value]]]] =
          ZQuery.fromRequest(SourceRead(key))(reads)
      }
    }

}

/**
 * The access for `ZQuery[Any, Nothing, A]`, ready to use.
 */
object ZQueryAccess extends ZQueryAccess[Any]
