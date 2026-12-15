/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * What a consumer holds: a value it reads when it needs it. Each `load` runs the view's sources at
 * that moment and builds the value then; nothing is kept between reads, so a slow source slows its
 * readers unless it is wrapped in a cache (`liveCache` on a model’s source).
 *
 * Invariant in `A` on purpose: ZIO's environment lookup returns any entry whose type is a subtype
 * of the requested one, so a covariant view of an aggregate would also answer a request for any
 * view it extends, and a consumer asking for a narrow view could receive a broader one, which reads
 * every source of the aggregate.
 */
trait View[F[+_], A] { self =>

  /**
   * Runs the plan's sources now and builds the value. A rejected load is a defect, `RejectedLoad`:
   * an application checks its views once at startup, so a later rejection is not an expected
   * outcome for the reader to handle.
   */
  def load: F[A]

  /**
   * Returns declared load failures as data. Defects and cancellation still propagate.
   */
  def attemptLoad: F[Either[LoadErrors, A]]

  /**
   * A view of one part: `view.map(_.server)` for a nested shape. It reads the same sources.
   */
  def map[B](f: A => B)(using F: Access[F]): View[F, B] =
    new View[F, B] {
      def load: F[B]  = F.map(self.load)(f)
      def attemptLoad = F.map(self.attemptLoad)(_.map(f))
    }

}

/**
 * View constructors.
 */
object View {

  /**
   * A view that runs `plan` directly on every `load`, executed by `R`.
   */
  def of[F[+_], Q[+_], E, A](plan: LoadPlan[Q, E, A])(using R: QueryRunner[F, Q]): View[F, A] =
    new View[F, A] {
      private def result =
        R.map(plan.directDetailed()(using R))(_.map(_.value).left.map(LoadErrors.fromIssues))
      def attemptLoad = R.run(result)
      def load: F[A]  = R.run(R.map(result)(_.fold(e => throw new RejectedLoad(e), identity)))
    }

}

/**
 * A view whose consumer may need a value committed after its cache last read, such as a row its own
 * system just wrote: `reload` refreshes that cache first. Narrowing keeps the capability.
 */
trait ReloadableView[F[+_], A] extends View[F, A] { self =>

  /**
   * Runs the refresh, then loads.
   */
  def reload: F[A]

  /**
   * Refreshes first and reports errors from the resulting load, which may serve stale data.
   */
  def attemptReload: F[Either[LoadErrors, A]]

  /**
   * A view of one part, reloading the same way.
   */
  final override def map[B](f: A => B)(using F: Access[F]): ReloadableView[F, B] =
    new ReloadableView[F, B] {
      def load: F[B]    = F.map(self.load)(f)
      def attemptLoad   = F.map(self.attemptLoad)(_.map(f))
      def attemptReload = F.map(self.attemptReload)(_.map(f))
      def reload: F[B]  = F.map(self.reload)(f)
    }

}

/**
 * Reloadable view constructors.
 */
object ReloadableView {

  /**
   * `view` whose `reload` runs `refresh` first, such as a live cache's `refresh`. Whatever
   * `refresh` returns is discarded; a refresh that keeps its last good value on failure leaves
   * `reload` reading that value.
   */
  def apply[F[+_], A](view: View[F, A], refresh: => F[Any])(using
    F: Access[F]
  ): ReloadableView[F, A] =
    new ReloadableView[F, A] {
      def load: F[A]    = view.load
      def attemptLoad   = view.attemptLoad
      def attemptReload = F.flatMap(refresh)(_ => view.attemptLoad)
      def reload: F[A]  = F.flatMap(refresh)(_ => view.load)
    }

}
