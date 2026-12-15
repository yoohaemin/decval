/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * The blueprint's view of a shape: every field is a loader in `F` that may fail with `E`. Name `E`
 * precisely; an unannotated member inherits it.
 */
type Load[F[+_], E] = [A] =>> Loader[F, E, A, Boolean]

/**
 * How one field gets its value: a program that reads source keys through a `SourceReader` and
 * yields found, not found, or failed. It declares what it will read before running, which is what
 * lets plans be inventoried and undeclared reads rejected.
 */
trait Loader[F[+_], +E, +A, +MayMiss <: Boolean] { self =>

  /**
   * Evaluate, reading sources only through `read`, which the plan supplies.
   */
  // Scala 3.9.0 Scaladoc drops this method when the dependent function is written as SourceReader[F].
  def run(
    read: (source: Source[F], key: String) => F[Either[Throwable, Option[SourceValue[source.Value]]]]
  )(using F: Access[F]): F[LoadResult[E, A]]

  /**
   * Every location this loader may read, in input and fallback order; the plan's inventory is built
   * from these.
   */
  def declarations: Vector[SourceDeclaration]

  /**
   * Every source key `run` may read; empty for a loader that performs no source I/O.
   */
  def dependencies: Vector[SourceKey[F]]

  /**
   * Tries `next` only when this loader found nothing; a failure here stops the chain. `next` is
   * forced lazily, so it may be a blueprint member defined later.
   */
  final def orElse[B >: A, E2, NextMayMiss <: Boolean](
    next: => Loader[F, E2, B, NextMayMiss]
  ): Loader[F, E | E2, B, scala.compiletime.ops.boolean.&&[
    MayMiss @scala.annotation.unchecked.uncheckedVariance,
    NextMayMiss
  ]] =
    new Loader[F, E | E2, B, scala.compiletime.ops.boolean.&&[
      MayMiss @scala.annotation.unchecked.uncheckedVariance,
      NextMayMiss
    ]] {
      // Forced only after construction, so the fallback may be a blueprint val defined later.
      private lazy val fallback: Loader[F, E2, B, NextMayMiss] = next
      lazy val declarations = self.declarations ++ fallback.declarations
      def dependencies      = self.dependencies ++ fallback.dependencies
      def run(read: SourceReader[F])(using F: Access[F]): F[LoadResult[E | E2, B]] =
        F.flatMap(self.run(read)) {
          case LoadResult.NotFound(_) => fallback.run(read)
          case decided                => F.pure(decided)
        }
    }

  /**
   * `None` when nothing was found anywhere; a failure still fails.
   */
  final def optionalIfMissing: Loader[F, E, Option[A], false] =
    new Loader[F, E, Option[A], false] {
      def declarations = self.declarations
      def dependencies = self.dependencies
      def run(read: SourceReader[F])(using F: Access[F]): F[LoadResult[E, Option[A]]] =
        F.map(self.run(read)) {
          case LoadResult.Found(value, resolution) => LoadResult.Found(Some(value), resolution)
          case LoadResult.NotFound(absent)         =>
            LoadResult.Found(None, Resolution(absent, None, Map.empty, None))
          case LoadResult.Failed(error) => LoadResult.Failed(error)
        }
    }

  /**
   * Loads both inputs independently. The first failure takes precedence over any absence. When both
   * succeed, the combined value keeps the left location and metadata without recording either
   * value.
   */
  final def zipWith[E2, B, L <: Loader[F, E2, B, Boolean], R](other: L)(
    combine: (A, B) => R
  ): Loader[F, E | E2, R, scala.compiletime.ops.boolean.||[
    MayMiss @scala.annotation.unchecked.uncheckedVariance,
    Loader.MayMissOf[L]
  ]] =
    Loader
      .independent[F, E | E2, R, scala.compiletime.ops.boolean.||[MayMiss, Loader.MayMissOf[L]]](
        Vector(self, other),
        LoadResult.NotFound(_)
      )(values => combine(values(0).asInstanceOf[A], values(1).asInstanceOf[B]))

  /**
   * Transforms the value found; provenance stays that of the value read. A transformation that can
   * reject belongs in the decoder (`emap`).
   */
  final def map[B](f: A => B): Loader[F, E, B, MayMiss] =
    new Loader[F, E, B, MayMiss] {
      def declarations                                                        = self.declarations
      def dependencies                                                        = self.dependencies
      def run(read: SourceReader[F])(using F: Access[F]): F[LoadResult[E, B]] =
        F.map(self.run(read)) {
          case LoadResult.Found(value, resolution) => LoadResult.Found(f(value), resolution)
          case LoadResult.NotFound(absent)         => LoadResult.NotFound(absent)
          case LoadResult.Failed(error)            => LoadResult.Failed(error)
        }
    }

  /**
   * `None` while a source this loader reads is unreachable (`FieldLoadError.Unavailable`), so the
   * field degrades instead of failing the load. Each load decides anew, so a later load that cannot
   * read the source reads `None` rather than an earlier value; a malformed value still fails.
   */
  final def optionalIfUnavailable: Loader[F, E, Option[A], MayMiss] =
    new Loader[F, E, Option[A], MayMiss] {
      def declarations = self.declarations
      def dependencies = self.dependencies
      def run(read: SourceReader[F])(using F: Access[F]): F[LoadResult[E, Option[A]]] =
        F.map(self.run(read)) {
          case LoadResult.Found(value, resolution) => LoadResult.Found(Some(value), resolution)
          case LoadResult.NotFound(absent)         => LoadResult.NotFound(absent)
          case LoadResult.Failed(FieldLoadError.Unavailable(location, _)) =>
            LoadResult.Found(None, Resolution(location, None, Map.empty, None))
          case LoadResult.Failed(error) => LoadResult.Failed(error)
        }
    }

}

/**
 * Constructors for fixed values and groups of loaders.
 */
object Loader {

  /**
   * Extracts the missing flag without widening a literal `false` or `true` to `Boolean`.
   */
  type MayMissOf[L] <: Boolean = L match {
    case Loader[f, e, a, m] => m
  }

  /**
   * Operations for loaders whose successful result is optional.
   */
  extension [F[+_], E, A](loader: Loader[F, E, Option[A], Boolean]) {

    /**
     * Treats a decoded `None` as absence at its original location, so fallback can run.
     */
    def missingIfNone: Loader[F, E, A, true] =
      new Loader[F, E, A, true] {
        def declarations = loader.declarations
        def dependencies = loader.dependencies
        def run(read: SourceReader[F])(using F: Access[F]): F[LoadResult[E, A]] =
          F.map(loader.run(read)) {
            case LoadResult.Found(Some(value), resolution) => LoadResult.Found(value, resolution)
            case LoadResult.Found(None, resolution)        => LoadResult.NotFound(resolution.source)
            case LoadResult.NotFound(absent)               => LoadResult.NotFound(absent)
            case LoadResult.Failed(error)                  => LoadResult.Failed(error)
          }
      }

  }

  /**
   * Supplies the same Scala value on every load without consulting the source reader. The label
   * identifies its origin in inspection. The value itself is never recorded.
   */
  def constant[F[+_], A](label: String, value: A): Loader[F, Nothing, A, false] =
    new Loader[F, Nothing, A, false] {
      // A native cell describes the origin, but the value is already available in every effect.
      private val cell     = nativeModel.cell[A](label)
      private val location = SourceKey(cell.source[Resolved](Right(value)), label)
      val declarations     = Vector(
        SourceDeclaration(
          location,
          nativeModel.native(cell.kind),
          sensitive = false,
          recordValue = false
        )
      )
      val dependencies   = Vector.empty
      private val result = LoadResult.Found(value, Resolution(location, None, Map.empty, None))
      def run(read: SourceReader[F])(using F: Access[F]): F[LoadResult[Nothing, A]] = F.pure(result)
    }

  /**
   * Fields that only make sense together, such as one client's credentials: `Some` when every
   * loader finds its value, `None` when none does, and missing when only some do, so a half-written
   * block fails the plan with `Missing` instead of reading as absent. A failure fails. The value is
   * not recorded: inspect the component fields' sources instead.
   */
  def allOrNone[F[+_], E1, E2, A, B, R](
    a: Loader[F, E1, A, Boolean],
    b: Loader[F, E2, B, Boolean]
  )(combine: (A, B) => R): Loader[F, E1 | E2, Option[R], true] =
    together[F, E1 | E2, R](Vector(a, b)) { values =>
      combine(values(0).asInstanceOf[A], values(1).asInstanceOf[B])
    }

  /**
   * Three fields that only make sense together; see the two-field `allOrNone`.
   */
  def allOrNone[F[+_], E1, E2, E3, A, B, C, R](
    a: Loader[F, E1, A, Boolean],
    b: Loader[F, E2, B, Boolean],
    c: Loader[F, E3, C, Boolean]
  )(combine: (A, B, C) => R): Loader[F, E1 | E2 | E3, Option[R], true] =
    together[F, E1 | E2 | E3, R](Vector(a, b, c)) { values =>
      combine(
        values(0).asInstanceOf[A],
        values(1).asInstanceOf[B],
        values(2).asInstanceOf[C]
      )
    }

  // Callers supply a nonempty vector and recover input types in the same order as traverse.
  private def independent[F[+_], E, R, M <: Boolean](
    loaders: Vector[Loader[F, E, Any, Boolean]],
    onEmpty: SourceKey[?] => LoadResult[Nothing, R]
  )(combine: Vector[Any] => R): Loader[F, E, R, M] =
    new Loader[F, E, R, M] {
      lazy val declarations = loaders.flatMap(_.declarations)
      def dependencies      = loaders.flatMap(_.dependencies)
      def run(read: SourceReader[F])(using F: Access[F]): F[LoadResult[E, R]] =
        F.map(F.traverse(loaders)(_.run(read))) { results =>
          val failure = results.collectFirst { case LoadResult.Failed(error) =>
            LoadResult.Failed(error)
          }
          failure.getOrElse[LoadResult[E, R]] {
            val found = results.collect { case LoadResult.Found(value, resolution) =>
              value -> resolution
            }
            results.collectFirst { case LoadResult.NotFound(key) => key } match {
              case Some(key) if found.isEmpty => onEmpty(key)
              case Some(key)                  => LoadResult.NotFound(key)
              case None                       =>
                LoadResult.Found(combine(found.map(_._1)), found.head._2.copy(value = None))
            }
          }
        }
    }

  private def together[F[+_], E, R](
    loaders: Vector[Loader[F, E, Any, Boolean]]
  )(combine: Vector[Any] => R): Loader[F, E, Option[R], true] =
    independent[F, E, Option[R], true](
      loaders,
      key => LoadResult.Found(None, Resolution(key, None, Map.empty, None))
    )(values => Some(combine(values)))

}

/**
 * The outcome of one loader: a value with its provenance, nothing at the last location tried, or a
 * failure that stops the fallback chain.
 */
enum LoadResult[+E, +A] {

  case Found(value: A, resolution: Resolution)

  /**
   * `absent` names the missing input. A fallback gives its last attempt and a group gives the first
   * missing input.
   */
  case NotFound(absent: SourceKey[?])

  case Failed(error: E)

}

/**
 * A field no source provided: the plan-level error for a loader that ended in `NotFound`.
 */
final case class Missing(field: String)
