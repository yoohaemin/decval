/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * What inspection shows for one field: the recorded value, a redaction for a sensitive field, or
 * nothing when the value was never recorded.
 */
enum InspectedValue {

  case Value(value: ValueModel#Recorded)

  case Redacted

  case Unavailable

  /**
   * How this reads in a report: the rendered value, `<redacted>`, or `<unavailable>`.
   */
  def render: String = this match {
    case Value(value) => value.render
    case Redacted     => "<redacted>"
    case Unavailable  => "<unavailable>"
  }

}

/**
 * Restrictions follow a source key across fields and fallbacks. Read grants remain field-specific.
 */
private[decval] final class InspectionPolicy(fields: Vector[FieldDeclaration]) {

  import InspectedValue.*

  private[decval] lazy val sensitive: Set[SourceKey[?]] =
    fields.iterator.flatMap(_.sources).filter(_.sensitive).map(_.source).toSet

  private lazy val unrecorded: Set[SourceKey[?]] =
    fields.iterator.flatMap(_.sources).filterNot(_.recordValue).map(_.source).toSet

  /**
   * The field must declare its own winning location, even if another field declares it. Sensitivity
   * is checked first, so a redacted field does not reveal whether it has a value.
   */
  private[decval] def inspect(
    field: FieldDeclaration,
    location: SourceKey[?],
    value: Option[ValueModel#Recorded],
    readable: Boolean
  ): InspectedValue =
    if (!field.sources.exists(_.source == location) || (sensitive(location) && !readable))
      Redacted
    else if (unrecorded(location)) Unavailable
    else value.fold[InspectedValue](Unavailable)(Value(_))

}

/**
 * One line of an inspection report: the field, the location that won, and what may be shown of its
 * value.
 */
final case class InspectedField(
  field: String,
  source: SourceKey[?],
  value: InspectedValue
)

/**
 * Safe projections of a load: provenance for every field with sensitive values redacted, so the
 * report can be logged or displayed.
 */
object Inspection {

  /**
   * Every sensitive field redacted.
   */
  def safe(loaded: Loaded[?]): Vector[InspectedField] = safe(loaded, Set.empty)

  /**
   * Reveals the sensitive fields named exactly in `readableSensitiveFields`. Caution: the names are
   * field names, not keys, and a field declared `unrecorded` stays unavailable whatever the
   * allowlist says.
   */
  def safe(loaded: Loaded[?], readableSensitiveFields: Set[String]): Vector[InspectedField] = {
    val policy = new InspectionPolicy(loaded.resolutions.map(_.declaration))
    loaded.resolutions.map { case ResolvedField(declaration, resolution) =>
      val readable = readableSensitiveFields(declaration.field)
      InspectedField(
        declaration.field,
        resolution.source,
        policy.inspect(declaration, resolution.source, resolution.value, readable)
      )
    }
  }

}
