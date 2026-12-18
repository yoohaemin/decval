/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * Why an administrative operation was refused: the field is unknown, not read from the managed
 * store, required, given an invalid value, or the store failed.
 */
enum ManagementError {

  case UnknownField(field: String)

  case NotWritable(field: String)

  case RequiredField(field: String)

  case InvalidValue(field: String, error: DecodeError)

  case Storage(error: StorageError)

}

/**
 * One field as the manager sees it: the revision of its stored override, if any, and its value
 * under the inspection policy.
 */
final case class ManagedField(
  field: String,
  currentRevision: Option[Long],
  currentValue: InspectedValue
)

/**
 * Administration over the store behind a `StoredSource`: every declaration of this model that reads
 * from that source is writable, validated by every decoder of this model that reads the same key
 * from it. Declarations of other sources or other models are not this manager's.
 */
trait Management extends Storage {

  /**
   * Administration of the fields a plan reads from one stored source: set and remove overrides
   * validated by the fields' own decoders, and project current values and history, revealing only
   * the sensitive fields the caller names. Construction rejects duplicate names and required names
   * that are not writable.
   */
  final class StoreManager[F[+_], Write, Recorded](
    declarations: Vector[FieldDeclaration],
    source: StoredSource[F, Write, Recorded],
    requiredFields: Set[String]
  )(using F: Access[F]) {

    require(
      declarations.map(_.field).distinct.size == declarations.size,
      "field names must be unique"
    )

    private val policy = new InspectionPolicy(declarations)

    // Writable at the first location on this manager's source declared by this model; projections
    // apply the field's strictest options for that location.
    private val targets: Vector[(FieldDeclaration, Option[SourceKey[?]])] =
      declarations.map { declaration =>
        declaration -> declaration.sources
          .find(declared => (declared.source.ref eq source) && decoder(declared).nonEmpty)
          .map(_.source)
      }

    require(
      requiredFields.subsetOf(targets.collect { case (field, Some(_)) => field.field }.toSet),
      "required fields must name writable fields"
    )

    // Keys, not names: no field can remove a key a required field reads, by alias or fallback.
    private val requiredKeys: Set[String] = (for {
      declaration <- declarations if requiredFields(declaration.field)
      declared    <- declaration.sources if declared.source.ref eq source
    } yield declared.source.key).toSet

    private def target(field: String): Either[ManagementError, (FieldDeclaration, SourceKey[?])] =
      targets
        .find(_._1.field == field)
        .toRight(ManagementError.UnknownField(field))
        .flatMap((declaration, location) =>
          location.map(declaration -> _).toRight(ManagementError.NotWritable(field))
        )

    private def stored[A, B](
      checked: Either[ManagementError, A]
    )(call: A => F[Either[StorageError, B]]): F[Either[ManagementError, B]] =
      checked.fold(
        error => F.pure(Left(error)),
        a => F.map(call(a))(_.left.map(ManagementError.Storage(_)))
      )

    /**
     * Every field with its stored override, revealing the sensitive fields named exactly in
     * `readableSensitiveFields`.
     */
    def overrides(
      readableSensitiveFields: Set[String]
    ): F[Either[StorageError.Unavailable, Vector[ManagedField]]] =
      F.map(source.store.current(targets.flatMap(_._2.map(_.key)).distinct))(_.map { current =>
        targets.map { (declaration, location) =>
          val entry = location.flatMap(location => current.get(location.key))
          ManagedField(
            declaration.field,
            entry.map(_.revision),
            location.fold[InspectedValue](InspectedValue.Unavailable)(location =>
              policy.inspect(
                declaration,
                location,
                entry.map(entry => Recorded(entry.value)),
                readableSensitiveFields(declaration.field)
              )
            )
          )
        }
      })

    /**
     * The stored history of a field's key, revealing it if the field is named in
     * `readableSensitiveFields`. Inspection applies only to values. Callers must authorize access
     * to the recorded change metadata separately.
     */
    def history(
      field: String,
      readableSensitiveFields: Set[String]
    ): F[Either[ManagementError, Vector[HistoryEntry[InspectedValue, Recorded]]]] =
      stored(target(field)) { (declaration, location) =>
        val readable = readableSensitiveFields(field)
        F.map(source.store.history(location.key))(_.map(_.map { entry =>
          entry.copy(value =
            entry.value.map(value =>
              policy.inspect(declaration, location, Some(Recorded(value)), readable)
            )
          )
        }))
      }

    /**
     * Checks the proposed override against every decoder for this key on this source. The store
     * checks `expected` to prevent lost updates. Rules that compare fields run when the plan loads,
     * so a successful write can still lead to a rejected load.
     */
    def set(
      field: String,
      value: Value,
      expected: ExpectedRevision,
      change: Write
    ): F[Either[ManagementError, StoreEntry[Recorded]]] = {
      // Every decoder that loads this location, by any field, alias or fallback, must accept it.
      val validated = target(field).flatMap { (_, location) =>
        (for {
          declaration <- declarations.iterator
          declared    <- declaration.sources if declared.source == location
          decoder     <- decoder(declared)
        } yield decoder.checked(value)).collectFirst { case Left(error) =>
          ManagementError.InvalidValue(field, error)
        }
          .toLeft(location.key)
      }
      stored(validated)(source.store.set(_, value, expected, change))
    }

    /**
     * Removes a field's override at exactly `expected`. Refused for a key any required field
     * depends on.
     */
    def remove(
      field: String,
      expected: ExpectedRevision.Exact,
      change: Write
    ): F[Either[ManagementError, HistoryEntry[Nothing, Recorded]]] = {
      val checked =
        target(field)
          .map(_._2.key)
          .filterOrElse(!requiredKeys(_), ManagementError.RequiredField(field))
      stored(checked)(source.store.remove(_, expected, change))
    }

  }

}
