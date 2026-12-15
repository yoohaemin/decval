/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.internal

import decval.*

/**
 * The type the macro applies a shape to in order to tell leaf members, `FieldMarker[A]`, from
 * nested shapes, `S[FieldMarker]`.
 */
private[decval] final class FieldMarker[+A]

/**
 * One leaf of a plan at runtime: its declaration, and its loader with the value type erased.
 */
private[decval] final class PlanField[F[+_], +E](
  /**
   * The field's name and the locations it may be read from.
   */
  val declaration: FieldDeclaration,
  /**
   * The field's loader, its value type erased.
   */
  val loader: Loader[F, E, Any, Boolean],
  /**
   * Whether this field may produce an absent result.
   */
  val mayMiss: Boolean
)

// Only `LoadPlan.of` reaches this erased runtime boundary, after the macro checks field types.
/**
 * The erased half of `LoadPlan.of`: evaluates every leaf, then collects errors or hands the values
 * to the shape's generated class.
 */
private[decval] object PlanInternal {

  /**
   * A leaf with the dotted name computed by the macro.
   */
  def field[F[+_], E](
    name: String,
    loader: Loader[F, E, Any, Boolean],
    mayMiss: Boolean
  ): PlanField[F, E] =
    new PlanField(FieldDeclaration(name, loader.declarations), loader, mayMiss)

  /**
   * `build` receives each field's value at the field's index and returns the loaded shape.
   */
  def plan[F[+_], E, A](
    fields: Seq[PlanField[F, E]],
    build: Array[Any] => A
  ): LoadPlan[F, E, A] = {
    val vector       = fields.toVector
    val declarations = vector.map(_.declaration)
    val policy       = new InspectionPolicy(declarations)
    new LoadPlan(
      declarations,
      vector.flatMap(_.loader.dependencies),
      evaluate(build, vector, policy, _)(using _)
    )
  }

  private def evaluate[F[+_], E, A](
    build: Array[Any] => A,
    fields: Vector[PlanField[F, E]],
    policy: InspectionPolicy,
    read: SourceReader[F]
  )(using F: Access[F]): F[Either[Vector[LoadIssue[E]], Loaded[A]]] =
    // Each result travels with its index, so the pairing does not rest on `traverse`'s order.
    F.map(F.traverse(fields.zipWithIndex) { (field, index) =>
      F.map(field.loader.run(read))((field, index, _))
    }) { results =>
      val (errors, found) =
        results.partitionMap[LoadIssue[E], (PlanField[F, E], Int, Any, Resolution)] {
          case (field, index, LoadResult.Found(value, resolution)) =>
            Right((field, index, value, resolution))
          case (field, _, LoadResult.NotFound(_)) =>
            if (field.mayMiss)
              Left(
                LoadIssue(
                  Some(field.declaration.field),
                  Missing(field.declaration.field).asInstanceOf[E]
                )
              )
            else
              throw new InvalidLoadPlan(
                s"Non-missing loader returned NotFound for '${field.declaration.field}'"
              )
          case (field, _, LoadResult.Failed(failure)) =>
            Left(LoadIssue.forField(field.declaration, failure, policy))
        }
      if (errors.nonEmpty) Left(errors)
      else {
        val values = new Array[Any](fields.size)
        found.foreach((_, index, value, _) => values(index) = value)
        Right(
          Loaded(
            build(values),
            found.map((field, _, _, resolution) => ResolvedField(field.declaration, resolution))
          )
        )
      }
    }

}
