/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package outside

import munit.FunSuite

final class ImportSuite extends FunSuite {

  test("ZIO and ZQuery wildcard imports coexist with Decval") {
    import decval.*
    import zio.*
    import zio.query.*
    val cause: Cause[String]             = Cause.fail("error")
    val failure: LoadCause               = LoadCause(new IllegalStateException)
    val effect: UIO[Resolved[Int]]        = ZIOAccess.pure(1)
    val query: ZQuery[Any, Nothing, Int] = ZQueryAccess.pure(1)
    assertEquals(cause.failureOption, Some("error"))
    assertEquals(failure.toString, "java.lang.IllegalStateException")
    val result = Unsafe.unsafe(implicit unsafe =>
      Runtime.default.unsafe.run(effect.zip(query.run)).getOrThrowFiberFailure()
    )
    assertEquals(result, (1, 1))
  }

  test("Cats and Fetch wildcard imports coexist with Decval") {
    import decval.*
    import cats.*
    import cats.effect.*
    import fetch.*
    val plain: Id[Int]           = DirectAccess.pure(1)
    val effect: IO[Resolved[Int]] = IOAccess.pure(plain)
    val query: Fetch[IO, Int]    = FetchAccess.pure(plain).toFetch
    assertEquals(plain, 1)
    import cats.effect.unsafe.implicits.global
    assertEquals(effect.unsafeRunSync(), 1)
    assertEquals(Fetch.run[IO](query).unsafeRunSync(), 1)
  }

}
