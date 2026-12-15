/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import scala.reflect.ClassTag

import zio.{ IO, Tag, UIO, ZEnvironment, ZIO }

/**
 * One reader per view of an aggregate shape `C`, built by `ZIOAccess.views[C](blueprint)`: `C`
 * itself and every shape `C` extends, each reading only its own sources. `Env` is the intersection
 * of `View[UIO, V[Resolved]]` for every view `V`, so `environment` provides each consumer exactly
 * the view it asks for.
 */
final class Views[C[_[+_]], Env] private[decval] (
  entries: Vector[Views.Entry],
  checks: Vector[(Class[?], Any => Vector[Any])]
) {

  /**
   * Adds a check of shape `V`'s value, returning the errors that reject it, none to accept it. It
   * runs on every load of `V` and of every view that extends `V`, and on the startup read of `C` in
   * `environment`; a later rejection makes that load die with `RejectedLoad`.
   */
  inline def validate[V[_[+_]]](check: V[Resolved] => Vector[Any])(using
    @scala.annotation.implicitNotFound(
      "Cannot validate ${V}: aggregate ${C} must extend the requested view."
    )
    evidence: C[Resolved] <:< V[Resolved]
  ): Views[C, Env] =
    withCheck(scala.compiletime.summonInline[ClassTag[V[Resolved]]].runtimeClass, check)

  /**
   * `validate` once the shape's class is known. Every view's value is an instance of its shape, so
   * a check registered for `shape` receives a value of its own type whenever it is selected.
   */
  private[decval] def withCheck[A](shape: Class[?], check: A => Vector[Any]): Views[C, Env] =
    new Views(entries, checks :+ (shape -> check.asInstanceOf[Any => Vector[Any]]))

  private def applicable(shape: Class[?]): Any => Vector[Any] = {
    val matching = checks.collect {
      case (checked, check) if checked.isAssignableFrom(shape) => check
    }
    value => matching.flatMap(_(value))
  }

  /**
   * The startup check: reads the whole of `C` once and runs every check, failing with the errors;
   * otherwise the environment holding one view per shape. Nothing is kept from this read: each view
   * reads its sources again on every load.
   */
  def environment: IO[LoadErrors, ZEnvironment[Env]] = {
    val whole = entries.head
    whole.read(applicable(whole.shape)).absolve.as {
      entries
        .foldLeft(ZEnvironment.empty: ZEnvironment[Any]) { (environment, entry) =>
          val check = applicable(entry.shape)
          val view  = new View[UIO, Any] {
            def attemptLoad    = entry.read(check)
            def load: UIO[Any] = attemptLoad.flatMap {
              case Right(value) => ZIO.succeed(value)
              case Left(errors) => ZIO.die(new RejectedLoad(errors))
            }
          }
          // The entry's tag is the tag of this view's type; the view is erased here only so that
          // one fold builds every entry.
          environment.add(view)(using entry.tag.asInstanceOf[Tag[View[UIO, Any]]])
        }
        .asInstanceOf[ZEnvironment[Env]]
    }
  }

}

/**
 * The views' entries, built by the macro.
 */
private[decval] object Views {

  /**
   * One view as the macro builds it.
   */
  final class Entry private[decval] (
    /**
     * The view's shape, which checks are matched against.
     */
    private[decval] val shape: Class[?],
    /**
     * The tag of the view's `View` type.
     */
    private[decval] val tag: Tag[?],
    /**
     * A read of the view's plan with a check applied.
     */
    private[decval] val read: (Any => Vector[Any]) => UIO[Either[LoadErrors, Any]]
  )

  /**
   * The entry for `plan`, the plan of shape `shape`, run by `runner`.
   */
  def entry[Q[+_], E, A](
    plan: LoadPlan[Q, E, A],
    shape: Class[?],
    runner: QueryRunner[UIO, Q],
    tag: Tag[View[UIO, A]]
  ): Entry =
    new Entry(
      shape,
      tag,
      check =>
        runner.run(
          runner.map(plan.validate(loaded => check(loaded.value)).directDetailed()(using runner))(
            _.map(_.value).left.map(LoadErrors.fromIssues)
          )
        )
    )

  /**
   * The views of `C` from their entries, `C`'s first.
   */
  def of[C[_[+_]], Env](entries: Vector[() => Entry]): Views[C, Env] =
    new Views(entries.map(_()), Vector.empty)

}
