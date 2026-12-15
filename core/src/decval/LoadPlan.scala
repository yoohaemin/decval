/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * A blueprint bound to its loaders: the complete inventory of fields and source keys it will read,
 * and one evaluation that either loads every field or reports every failure. Built by
 * `LoadPlan.of`; run with `direct()` or read through a `View`.
 */
final class LoadPlan[F[+_], +E, +A] private[decval] (
  /**
   * Every field and the locations it may be read from, known before any read.
   */
  val declarations: Vector[FieldDeclaration],
  /**
   * Every source key the plan may read; a load reads no other.
   */
  val dependencies: Vector[SourceKey[F]],
  private[decval] val run: (SourceReader[F], Access[F]) => F[
    Either[Vector[LoadIssue[E]], Loaded[A]]
  ]
) {

  /**
   * Loads by reading the sources now. It reads only the keys in `dependencies`: a loader that reads
   * any other key fails the load with `InvalidLoadPlan`, so the inventory is a plan's whole I/O.
   */
  def direct()(using F: Access[F]): F[Either[Vector[E], Loaded[A]]] =
    F.map(directDetailed())(_.left.map(_.map(_.error)))

  /**
   * Runs once like `direct`, retaining the logical field of each loader failure.
   */
  def directDetailed()(using F: Access[F]): F[Either[Vector[LoadIssue[E]], Loaded[A]]] = {
    val declared: Set[(Source[?], String)] =
      dependencies.map(dependency => (dependency.source: Source[?]) -> dependency.key).toSet
    val captures = dependencies
      .map(_.source)
      .distinct
      .flatMap(source => source.capture.map(effect => F.map(effect)(source -> _)))
    def evaluate(readers: Map[Source[F], Source[F]]) = run(
      (source, key) =>
        if (declared((source, key))) {
          // Each captured reader has its original source's path-dependent Value type.
          readers
            .getOrElse(source, source)
            .lookup(key)
            .asInstanceOf[F[Either[Throwable, Option[SourceValue[source.Value]]]]]
        } else F.flatMap(F.pure(()))(_ => throw InvalidLoadPlan.undeclared(source, key)),
      F
    )
    if (captures.isEmpty) evaluate(Map.empty)
    else F.flatMap(F.traverse(captures)(identity))(pairs => evaluate(pairs.toMap))
  }

  /**
   * Decides, never changes: `check` reads each successful load, provenance included, and returns
   * the errors that reject it, none to accept it as it is. The plan then fails with its own errors
   * or the check's. Runs after every successful evaluation.
   */
  def validate[E2](check: Loaded[A] => Vector[E2]): LoadPlan[F, E | E2, A] =
    new LoadPlan(
      declarations,
      dependencies,
      (read, F) =>
        F.map(run(read, F))(_.flatMap { loaded =>
          val errors = check(loaded)
          Either.cond(errors.isEmpty, loaded, errors.map(LoadIssue(None, _)))
        })
    )

  /**
   * Transforms each successful value, retaining its original provenance. A transformation that can
   * reject a load belongs in `validate`.
   */
  def map[B](f: A => B): LoadPlan[F, E, B] =
    new LoadPlan(
      declarations,
      dependencies,
      (read, F) => F.map(run(read, F))(_.map(loaded => Loaded(f(loaded.value), loaded.resolutions)))
    )

}

/**
 * Plan constructors: `of` from a blueprint, `independent` for a program that reads no source.
 */
object LoadPlan {

  /**
   * Builds a plan from a blueprint: an implementation of `C[Load[F, E]]` whose fields are loaders.
   */
  transparent inline def of[C[_[+_]]](inline blueprint: Any): LoadPlan[?, ?, C[Resolved]] =
    ${ PlanMacros.planAsImpl[C]('blueprint) }

  /**
   * A custom program, evaluated on every load, that the caller asserts performs no source I/O; its
   * value has no resolutions.
   */
  def independent[F[+_], E, A](evaluate: => F[Either[Vector[E], A]]): LoadPlan[F, E, A] =
    new LoadPlan(
      Vector.empty,
      Vector.empty,
      (_, F) => F.map(evaluate)(_.map(Loaded(_, Vector.empty)).left.map(_.map(LoadIssue(None, _))))
    )

}

/**
 * A plan that cannot be evaluated as declared, raised when construction detects it.
 */
final class InvalidLoadPlan(message: String) extends IllegalArgumentException(message)

/**
 * Constructors for the plan errors the library raises.
 */
private[decval] object InvalidLoadPlan {

  /**
   * A loader read a key its plan does not declare; names the source label and key, never a value.
   */
  def undeclared(source: Source[?], key: String): InvalidLoadPlan =
    new InvalidLoadPlan(
      s"a loader read '$key' of ${source} without declaring it in its dependencies"
    )

}
