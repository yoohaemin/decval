/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.time.Instant

/**
 * The precondition of a write: the path must be absent, or at exactly this revision.
 */
enum ExpectedRevision {

  case Absent

  case Exact(value: Long)

}

/**
 * Why a store operation failed: a revision precondition did not hold, one batch named a path twice,
 * or the store could not be reached.
 */
enum StorageError {

  case Conflict(path: String, expected: ExpectedRevision, actual: Option[Long])

  case DuplicatePath(path: String)

  case Unavailable(cause: LoadCause)

}

/**
 * One write or removal of a path, whose `value` is `None` for a removal; a store's entries carry
 * its model's values, a manager's their inspection.
 */
final case class HistoryEntry[+V, +C](
  path: String,
  value: Option[V],
  revision: Long,
  changedAt: Instant,
  change: C
) {

  override def toString: String = s"HistoryEntry(revision=$revision)"

}

/**
 * Versioned storage of this model's values: `object db extends JsonModel with Storage`.
 */
trait Storage extends ValueModel {

  /**
   * The current value at a path with its revision and the change that set it.
   */
  final case class StoreEntry[+C](
    path: String,
    value: Value,
    revision: Long,
    changedAt: Instant,
    change: C
  ) {

    override def toString: String = s"StoreEntry(revision=$revision)"

  }

  /**
   * One write in a batch: the path, the value, and the revision it expects to replace.
   */
  final case class StoreUpdate(
    path: String,
    value: Value,
    expected: ExpectedRevision
  ) {

    override def toString: String = "StoreUpdate(<hidden>)"

  }

  /**
   * The contract a store implements: current values by path, per-path history, and atomic writes
   * and removals guarded by expected revisions. The application defines C. The store records one
   * change per operation, shared by every entry in a batch. Use Unit when no additional information
   * is needed.
   */
  trait VersionedStore[F[+_], C] {

    /**
     * The latest entry of each requested path that has one.
     */
    def current(
      paths: Vector[String]
    ): F[Either[StorageError.Unavailable, Map[String, StoreEntry[C]]]]

    /**
     * Every write and removal of a path, oldest first.
     */
    def history(path: String): F[Either[StorageError.Unavailable, Vector[HistoryEntry[Value, C]]]]

    /**
     * Writes all updates atomically or none: any revision mismatch or repeated path fails the
     * batch. Revisions are assigned in order.
     */
    def setAll(
      updates: Vector[StoreUpdate],
      change: C
    ): F[Either[StorageError, Vector[StoreEntry[C]]]]

    /**
     * `setAll` of one update.
     */
    final def set(path: String, value: Value, expected: ExpectedRevision, change: C)(using
      F: Access[F]
    ): F[Either[StorageError, StoreEntry[C]]] =
      F.map(setAll(Vector(StoreUpdate(path, value, expected)), change))(_.map(_.head))

    /**
     * Removes a path whose current revision is exactly `expected`.
     */
    def remove(
      path: String,
      expected: ExpectedRevision.Exact,
      change: C
    ): F[Either[StorageError.Conflict | StorageError.Unavailable, HistoryEntry[Nothing, C]]]

  }

  /**
   * Keeps only its history; the current entries are the latest of each path that is not a removal.
   */
  final class InMemoryVersionedStore[F[+_], C] private (
    log: AtomicState[F, Vector[HistoryEntry[Value, C]]],
    F: RuntimeAccess[F]
  ) extends VersionedStore[F, C] {

    override def current(paths: Vector[String]) =
      F.map(log.get)(entries => Right(latest(entries).filter((path, _) => paths.contains(path))))

    override def history(path: String) =
      F.map(log.get)(entries => Right(entries.filter(_.path == path)))

    /**
     * Writes all updates atomically or none: any revision mismatch or repeated path fails the
     * batch. Revisions are assigned in order.
     */
    override def setAll(
      updates: Vector[StoreUpdate],
      change: C
    ): F[Either[StorageError, Vector[StoreEntry[C]]]] =
      append { (entries, now) =>
        val (paths, current) = (updates.map(_.path), latest(entries))
        paths
          .diff(paths.distinct)
          .map(StorageError.DuplicatePath(_))
          .concat(updates.flatMap(update => conflict(current, update.path, update.expected)))
          .headOption
          .toLeft {
            val stored = updates.zipWithIndex.map { (update, index) =>
              StoreEntry(update.path, update.value, entries.size + 1L + index, now, change)
            }
            stored -> stored.map(entry =>
              HistoryEntry(entry.path, Some(entry.value), entry.revision, now, change)
            )
          }
      }

    /**
     * Removes a path whose current revision is exactly `expected`.
     */
    override def remove(
      path: String,
      expected: ExpectedRevision.Exact,
      change: C
    ): F[Either[StorageError.Conflict, HistoryEntry[Nothing, C]]] =
      append { (entries, now) =>
        val removal = HistoryEntry(path, None, entries.size + 1L, now, change)
        conflict(latest(entries), path, expected).toLeft(removal -> Vector(removal))
      }

    // One serialized step that either fails, leaving the log unchanged, or appends. The clock is
    // read inside it, so revision order is also time order.
    private def append[E <: StorageError, A](
      step: (Vector[HistoryEntry[Value, C]], Instant) => Either[
        E,
        (A, Vector[HistoryEntry[Value, C]])
      ]
    ): F[Either[E, A]] =
      log.modifyEffect { entries =>
        F.map(F.now)(now =>
          step(entries, now).fold(
            error => (Left(error), entries),
            (result, added) => (Right(result), entries ++ added)
          )
        )
      }

    private def latest(entries: Vector[HistoryEntry[Value, C]]): Map[String, StoreEntry[C]] =
      entries.groupMapReduce(_.path)(identity)((_, later) => later).collect {
        case (path, HistoryEntry(_, Some(value), revision, changedAt, change)) =>
          path -> StoreEntry(path, value, revision, changedAt, change)
      }

    private def conflict(
      current: Map[String, StoreEntry[C]],
      path: String,
      expected: ExpectedRevision
    ): Option[StorageError.Conflict] = {
      val actual  = current.get(path).map(_.revision)
      val matches = expected match {
        case ExpectedRevision.Absent          => actual.isEmpty
        case ExpectedRevision.Exact(revision) => actual.contains(revision)
      }
      Option.unless(matches)(StorageError.Conflict(path, expected, actual))
    }

  }

  /**
   * Builds the reference store on an access's atomic state.
   */
  object InMemoryVersionedStore {

    /**
     * A fresh, empty store. Caution: in memory only; it exists for tests and references, not for
     * production state.
     */
    def make[F[+_], C](F: RuntimeAccess[F]): F[InMemoryVersionedStore[F, C]] =
      F.map(F.state(Vector.empty[HistoryEntry[Value, C]]))(new InMemoryVersionedStore(_, F))

  }

  /**
   * Bridges a store into a readable source whose values carry their revision as the version. A
   * `StoreManager` over this source may write every declaration of this model that reads from it.
   */
  final class StoredSource[F[+_], C](label: String, val store: VersionedStore[F, C])(using
    F: Access[F]
  ) extends Source[F](label) {

    override def read(
      paths: Vector[String]
    ): F[Either[Throwable, Map[String, SourceValue[Value]]]] =
      F.map(store.current(paths))(
        _.left
          .map(_.cause.throwable)
          .map(_.transform { (_, entry) =>
            SourceValue(entry.value, Map.empty, Some(entry.revision.toString))
          })
      )

  }

}
