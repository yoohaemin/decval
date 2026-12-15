/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * A loader failure with its declared field, or a program or plan check failure without one. Only
 * inspect `error` in trusted code. A plan can include ordinary decoder messages in its summary.
 * Constructing or copying an issue without the plan drops that permission.
 */
sealed case class LoadIssue[+E](field: Option[String], error: E) {

  private def decode(
    name: String,
    location: SourceKey[?],
    reason: DecodeError,
    declared: Option[String],
    showMessage: Boolean
  ): String = {
    def report(expected: Option[String], message: Option[String]): String = {
      val details = expected.map(t => s"expected $t").toList ++ message
      val suffix  = if (details.isEmpty) "" else details.mkString(" (", ", ", ")")
      s"$name: decode failure at ${location.ref.label}[${location.key}]$suffix"
    }
    reason match {
      // Only the outermost decoder declares a type. Nested errors supply their own.
      case DecodeError.At(DecodeSegment.Field(part), cause) =>
        decode(s"$name.$part", location, cause, None, showMessage)
      case DecodeError.At(DecodeSegment.Index(index), cause) =>
        decode(s"$name[$index]", location, cause, None, showMessage)
      case DecodeError.Expected(expected, _) => report(Some(expected), None)
      case DecodeError.Invalid(message)      => report(declared, Option.when(showMessage)(message))
    }
  }

  private[decval] final def summary(declared: Option[String], showMessage: Boolean): String =
    (field, error) match {
      case (Some(name), FieldLoadError.Decode(location, reason)) =>
        decode(name, location, reason, declared, showMessage)
      case (Some(name), FieldLoadError.Unavailable(location, _)) =>
        s"$name: unavailable at ${location.ref.label}[${location.key}]"
      case (_, Missing(_))                       => field.fold("missing")(name => s"$name: missing")
      case (_, FieldLoadError.Unavailable(_, _)) => "unavailable"
      case (_, FieldLoadError.Decode(_, _))      => "decode failure"
      case _ => field.fold("validation failure")(name => s"$name: validation failure")
    }

  override def toString: String = summary(None, false)

}

object LoadIssue {

  // Keep the typed pair intact. Only the plan knows whether this exact key may disclose a message.
  private[decval] def forField[E](
    declaration: FieldDeclaration,
    failure: E,
    policy: InspectionPolicy
  ): LoadIssue[E] = failure match {
    case FieldLoadError.Decode(location, _) =>
      val matches  = declaration.sources.filter(_.source == location)
      val types    = matches.map(_.decoder.valueType.toString).distinct
      val expected = types.headOption.filter(_ => types.size == 1)
      val ordinary = matches.nonEmpty && !policy.sensitive(location)
      new LoadIssue(Some(declaration.field), failure) {
        override def toString: String = summary(expected, ordinary)
      }
    case _ => LoadIssue(Some(declaration.field), failure)
  }

}

/**
 * Rejections in declaration order. Only inspect raw errors explicitly in trusted code.
 */
final class LoadErrors private (
  /**
   * The original failures.
   */
  val errors: Vector[Any],
  /**
   * The same failures with their logical fields when known.
   */
  val issues: Vector[LoadIssue[Any]]
) {

  /**
   * Wraps failures from a program with no field information.
   */
  def this(errors: Vector[Any]) = this(errors, errors.map(LoadIssue(None, _)))

  override def toString: String = issues.mkString("LoadErrors(", ", ", ")")

}

/**
 * Constructors for structured failures.
 */
object LoadErrors {

  /**
   * Preserves the fields returned by `directDetailed`.
   */
  def fromIssues(issues: Vector[LoadIssue[Any]]): LoadErrors =
    new LoadErrors(issues.map(_.error), issues)

}

/**
 * A load rejected by its plan or validation, raised as a defect by `View.load`.
 */
final class RejectedLoad private[decval] (failure: LoadErrors)
    extends RuntimeException(s"the load was rejected: $failure") {

  /**
   * Wraps rejections with no field information.
   */
  def this(errors: Vector[Any]) = this(new LoadErrors(errors))

  /**
   * Original errors for trusted inspection.
   */
  val errors: Vector[Any] = failure.errors

  /**
   * Failures with their logical fields when known.
   */
  val issues: Vector[LoadIssue[Any]] = failure.issues

}
