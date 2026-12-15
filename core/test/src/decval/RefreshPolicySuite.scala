/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.time.Duration

import munit.FunSuite

final class RefreshPolicySuite extends FunSuite {

  private def refresh[A](read: Either[Throwable, A], failures: Int) = SourceRefresh(read, failures)

  test("a cache policy accepts only its own batch type") {
    val errors = compileErrors("""
      def wrong[F[+_], S](c: LiveCache[F, S]) = c.policy.next(SourceRefresh(Right(42), 0))
    """)
    assert(errors.contains("Batch"), errors)
  }

  test("a conversion failure starts at one and a failed read keeps its cause and count") {
    val cause                       = new RuntimeException
    def convert(value: String): Int = throw cause
    val ok                          = refresh(Right("x"), 0)
    val failed                      = refresh[String](Left(cause), 3)
    assertEquals(ok.mapRead(convert), SourceRefresh[Int](Left(cause), 1))
    assertEquals(failed.mapRead(convert), SourceRefresh[Int](Left(cause), 3))
    val policy = RefreshPolicy
      .every(Duration.ofHours(1))
      .afterFailure(n => Duration.ofSeconds(n.toLong))
      .contramap[String](convert)
    assertEquals(policy.next(ok), Next.After(Duration.ofSeconds(1)))
    assertEquals(policy.next(failed), Next.After(Duration.ofSeconds(3)))
    assert(!refresh(Left(cause), 0).succeeded)
  }

  test("afterFailure replaces the delay only after an unsuccessful read") {
    val policy = RefreshPolicy.every(Duration.ofHours(24)).afterFailure(Duration.ofMinutes(1))
    assertEquals(policy.next(refresh(Right(1), 0)), Next.After(Duration.ofHours(24)))
    assertEquals(
      policy.next(refresh(Left(new RuntimeException), 1)),
      Next.After(Duration.ofMinutes(1))
    )
  }

  test("afterFailure grows with the count of unsuccessful reads in a row") {
    val policy =
      RefreshPolicy.every(Duration.ofHours(1)).afterFailure(n => Duration.ofSeconds(1L << n))
    assertEquals(
      (1 to 3).map(n => policy.next(refresh(Left(new RuntimeException), n))),
      (1 to 3).map(n => Next.After(Duration.ofSeconds(1L << n)))
    )
  }

  test("a refresh succeeded iff no read in a row failed") {
    assert(refresh(Right(1), 0).succeeded)
    assert(!refresh(Left(new RuntimeException), 1).succeeded)
  }

  test("contramap converts reads, and a conversion that throws is the read's failure") {
    val seen   = Vector.newBuilder[Either[String, Int]]
    val policy = RefreshPolicy[Int] { refresh =>
      seen += refresh.read.left.map(_.getMessage)
      Next.Stop
    }.contramap[String](_.toInt)
    policy.next(refresh(Right("42"), 0))
    policy.next(refresh(Right("x"), 0))
    assertEquals(seen.result(), Vector(Right(42), Left("For input string: \"x\"")))
  }

}
