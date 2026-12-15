/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * A source's known keys kept in memory and refreshed in the background, made by `liveCache` on a
 * model's source. The cache never runs a loop itself: an adapter (`ZIOAccess.keepFresh`,
 * `CatsEffectAccess.keepFresh`) asks `policy` with `first`, then sleeps, calls `refresh`, and asks
 * again, until the policy stops; it then calls `stop`.
 */
trait LiveCache[F[+_], +S] {

  /**
   * The batch of values returned by this cache’s source.
   */
  type Batch

  /**
   * The source to read in blueprints: the cached keys come from memory, other keys from the
   * underlying source.
   */
  def source: S

  /**
   * The policy deciding each next refresh, over this cache's own reads.
   */
  def policy: RefreshPolicy[Batch]

  /**
   * The construction read, for the policy's first decision.
   */
  def first: SourceRefresh[Batch]

  /**
   * Re-reads the keys now: a successful read replaces what the cache serves, a failed one keeps it.
   * Refreshes serialize; reads of `source` never wait for one.
   */
  def refresh: F[SourceRefresh[Batch]]

  /**
   * How this cache's reads have gone.
   */
  def status: F[SourceStatus]

  /**
   * Records that the loop ended.
   */
  def stop: F[Unit]

}
