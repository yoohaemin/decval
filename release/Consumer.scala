/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package outside

import decval.*
import zio.{ Runtime, UIO, Unsafe, ZIO }

object Consumer {

  enum Mode { case Active, Idle }

  trait Listener[F[+_]] { def port: F[Int] }

  trait Settings[F[+_]] extends Listener[F] { def host: F[String] }

  def main(args: Array[String]): Unit = {
    val mode = flatModel.enumOf[Mode]
    assert(mode.decode(flatModel.StringValue("Active")) == Right(Mode.Active))
    val number = nativeModel.cell[Int]("port")
    val source = number.source[Resolved](Right(8080))
    val plan   = LoadPlan.of[Listener](new Listener[DirectAccess.Loader] {
      def port = number.load(source)
    })
    assert(plan.direct().toOption.get.value.port == 8080)
    checkZio()
    checkCats()
  }

  private def checkZio(): Unit = {
    import ZIOAccess.given
    val number    = nativeModel.cell[Int]("port")
    val name      = nativeModel.cell[String]("host")
    val ports     = number.source[UIO](ZIO.succeed(Right(8080)))
    val hosts     = name.source[UIO](ZIO.succeed(Right("local")))
    val blueprint = new Settings[ZIOAccess.Loader] {
      def port = number.load(ports)
      def host = name.load(hosts)
    }
    val view    = View.of(LoadPlan.of[Settings](blueprint)).map(_.host)
    val views   = ZIOAccess.views[Settings](blueprint)
    val program = for {
      host     <- view.load
      env      <- views.environment
      listener <- env.get[View[UIO, Listener[Resolved]]].load
    } yield (host, listener.port)
    val result =
      Unsafe.unsafe(implicit u => Runtime.default.unsafe.run(program).getOrThrowFiberFailure())
    assert(result == ("local", 8080))
  }

  private def checkCats(): Unit = {
    import cats.effect.IO
    import cats.effect.unsafe.implicits.global
    import IOAccess.given
    val number = nativeModel.cell[Int]("port")
    val ports  = number.source[IO](IO.pure(Right(9090)))
    val plan   = LoadPlan.of[Listener](new Listener[IOAccess.Loader] {
      def port = number.load(ports)
    })
    assert(View.of(plan).load.unsafeRunSync().port == 9090)
  }

}
