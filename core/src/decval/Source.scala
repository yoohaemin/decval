/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/*
 * The source boundary, model-independent.
 *
 * A `Source` is a place values are read from: environment variables, a parsed file, a store, a
 * remote client. The application implements `read(keys)`; everything else here is the vocabulary
 * for talking about such a place. A `SourceValue` is one value as the source handed it over, with
 * what the source knew about it. A `SourceKey` is an address, key `k` of source `s`, used by
 * declarations ("will be read here") and resolutions ("came from here"). It retains the effect so
 * a plan can read the sources it declares. A `SourceReader` is how a loader obtains a value, so a
 * plan decides which reads it allows.
 */

/**
 * A place values are read from. `read(keys)` returns, in `F`, either a failure or the keys it found
 * in its own representation; a key it leaves out is absent. A model's `Source` subclass fixes
 * `Value` and adds the loader constructors; interpreters may specialise `lookup` to batch.
 */
abstract class Source[F[+_]](final val label: String) {

  /**
   * The representation this source hands over; a model's `Source` fixes it to the model's `Value`.
   */
  type Value

  /**
   * Reads the given keys, returning the ones found. Caution: must not throw; a failure belongs in
   * the `Left`.
   */
  def read(keys: Vector[String]): F[Either[Throwable, Map[String, SourceValue[Value]]]]

  /**
   * Reads one key; batching accesses override this to merge the reads of one step.
   */
  protected[decval] def lookup(key: String)(using
    F: Access[F]
  ): F[Either[Throwable, Option[SourceValue[Value]]]] =
    F.map(read(Vector(key)))(_.map(_.get(key)))

  /**
   * A memory-only reader fixed for one plan execution, when this source holds live state.
   */
  private[decval] def capture: Option[F[Source[F]]] = None

  // Final label, identity and rendering: a subclass can neither derive structural equality nor
  // print its state in errors.
  final override def equals(other: Any): Boolean = super.equals(other)

  final override def hashCode: Int = super.hashCode

  final override def toString = s"Source($label)"

}

/**
 * One value as a source handed it over: the value, free-form metadata such as a revision or an
 * ETag, and an opaque version for display and equality.
 */
final case class SourceValue[+V](
  value: V,
  metadata: Map[String, String],
  version: Option[String]
)

/**
 * A bare value with no metadata or version.
 */
object SourceValue {

  /**
   * Wraps a value with no metadata or version.
   */
  def apply[V](value: V): SourceValue[V] = SourceValue(value, Map.empty, None)

}

/**
 * An address: key `key` of source `ref`. Declarations say a field will be read here; resolutions
 * say a value came from here. No built-in categories of source.
 */
final case class SourceKey[F[+_]](ref: Source[F], key: String) {

  /**
   * The source to read when capturing this dependency.
   */
  def source: Source[F] = ref

}

/**
 * How a loader obtains one source key; the plan supplies it and rejects undeclared keys. The value
 * type follows the source.
 */
type SourceReader[F[+_]] =
  (source: Source[F], key: String) => F[Either[Throwable, Option[SourceValue[source.Value]]]]
