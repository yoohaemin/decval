/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.time.{ Duration, Instant }

/**
 * One read of a live cache's keys, as its policy sees it: what the source returned, and how many
 * reads in a row, this one included, failed. A read fails iff it is a `Left`.
 */
final case class SourceRefresh[+A](read: Either[Throwable, A], failures: Int) {

  /**
   * The source returned a value.
   */
  def succeeded: Boolean = read.isRight

  /**
   * The same refresh with `read`'s value transformed; a transformation that throws is the read's
   * failure. Each failed conversion starts at one because a pure policy has no history of earlier
   * conversions. A source failure keeps its original count.
   */
  def mapRead[B](f: A => B): SourceRefresh[B] =
    read match {
      case Left(error)  => SourceRefresh(Left(error), failures)
      case Right(value) =>
        val mapped = scala.util.Try(f(value)).toEither
        SourceRefresh(mapped, if (mapped.isLeft) 1 else 0)
    }

}

/**
 * What a policy decides after a read: read again after `delay`, or stop refreshing.
 */
enum Next {

  case After(delay: Duration)

  case Stop

}

/**
 * When a live cache is read next. The adapter asks once with the cache's construction read, then
 * after every refresh; refreshes of one cache never overlap, and a `Stop` ends them. A policy is
 * pure: it decides, the adapter sleeps.
 */
trait RefreshPolicy[-A] { self =>

  /**
   * The next step after `refresh`.
   */
  def next(refresh: SourceRefresh[A]): Next

  /**
   * After a failed read, reads again after `delay` instead.
   */
  final def afterFailure(delay: Duration): RefreshPolicy[A] =
    afterFailure(_ => delay)

  /**
   * After a failed read, reads again after `delay(failures)` instead: `failures` is one after the
   * first failed read, so a backoff can grow with it.
   */
  final def afterFailure(delay: Int => Duration): RefreshPolicy[A] =
    refresh => if (refresh.succeeded) self.next(refresh) else Next.After(delay(refresh.failures))

  /**
   * This policy over reads of `B`, converted to the reads this policy decides on.
   */
  final def contramap[B](f: B => A): RefreshPolicy[B] =
    refresh => self.next(refresh.mapRead(f))

}

/**
 * Policy constructors.
 */
object RefreshPolicy {

  /**
   * A policy deciding with `f`.
   */
  def apply[A](f: SourceRefresh[A] => Next): RefreshPolicy[A] = f(_)

  /**
   * Reads every `interval`, whatever the outcome.
   */
  def every(interval: Duration): RefreshPolicy[Any] = _ => Next.After(interval)

}

/**
 * How a live cache's reads have gone. `lastSuccess` is when a read last succeeded, which is how old
 * the data it serves is; `stopped` is set once its loop ends, because the policy returned `Stop` or
 * failed.
 */
final case class SourceStatus(
  label: String,
  lastSuccess: Option[Instant],
  lastAttempt: Instant,
  failures: Int,
  stopped: Boolean
)
