/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.internal

import java.time.Instant

import decval.SourceValue

/**
 * What a live cache serves and how its reads have gone: `served` is the last good read, or the
 * latest failure while no read has succeeded.
 */
private[decval] final case class LiveState[+V](
  served: Either[Throwable, Map[String, SourceValue[V]]],
  lastSuccess: Option[Instant],
  lastAttempt: Instant,
  failures: Int,
  stopped: Boolean
)
