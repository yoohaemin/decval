/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * Retains a failure's Throwable but renders only its class, since messages may carry values.
 */
final case class LoadCause(throwable: Throwable) {

  override def toString: String = Option(throwable).fold("null")(_.getClass.getName)

}

/**
 * Why one field could not be loaded: the source was unreachable, or the value found there did not
 * decode. A missing key is not an error here but `LoadResult.NotFound`.
 */
enum FieldLoadError {

  case Unavailable(location: SourceKey[?], cause: LoadCause)

  case Decode(location: SourceKey[?], error: DecodeError)

}
