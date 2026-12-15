/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite

import TestModel.*

final class ViewSuite extends FunSuite {

  import EvalAccess.given

  type F[A] = EvalAccess.Effect[A]

  trait Port[G[+_]] { def port: G[Int] }

  private def number(value: Int): Map[String, SourceValue[Value]] =
    Map("port" -> SourceValue(NumberValue(value)))

  test("a plain plan infers a direct view and evaluates once per call") {
    var calls = 0
    val plan  = LoadPlan.independent[Resolved, String, Int] {
      calls += 1
      if (calls == 2) Left(Vector("failed")) else Right(calls)
    }
    val view                           = View.of(plan)
    val projected: View[Resolved, Int] = view.map(_ * 10)
    assertEquals(calls, 0)
    assertEquals(projected.load, 10)
    assertEquals(projected.attemptLoad.left.map(_.errors), Left(Vector("failed")))
    assertEquals(projected.load, 30)
  }

  test("mapping an eager view refreshes exactly once per reload") {
    var reads = 0
    val view  = new View[Resolved, Int] {
      def load        = reads
      def attemptLoad = Right(reads)
    }
    val reloadable = ReloadableView[Resolved, Int](view, { reads += 1; () })
    val mapped     = reloadable.map(_ + 10)
    assertEquals(mapped.load, 10)
    assertEquals(mapped.reload, 11)
    assertEquals(mapped.attemptReload, Right(12))
  }

  test("detailed failures show the nested expected type and public address, never the input") {
    case class Route(destination: Int)
    trait Routes[G[+_]] {
      def routes: G[Vector[Route]]
      def port: G[Int]
    }
    var reads = 0
    val bad   =
      ObjectValue(scala.collection.immutable.VectorMap("destination" -> StringValue("secret")))
    val input = source[F]("private") { _ => () =>
      reads += 1
      Right(Map("private-key" -> SourceValue(ArrayValue(Vector(bad)))))
    }
    val plan = LoadPlan.of[Routes](new Routes[Load[F, FieldLoadError]] {
      def routes = input("private-key").sensitive.load(vector(product[Route](Tuple1(int))))
      def port   = input("absent").load(int)
    })
    val error = FieldLoadError.Decode(
      SourceKey(input, "private-key"),
      DecodeError.At(
        DecodeSegment.Index(0),
        DecodeError.At(DecodeSegment.Field("destination"), DecodeError.Expected("number", "string"))
      )
    )
    val expected =
      Vector(LoadIssue(Some("routes"), error), LoadIssue(Some("port"), Missing("port")))
    assertEquals(plan.directDetailed()().left.toOption.get, expected)
    assertEquals(reads, 2)
    assertEquals(plan.direct()().left.toOption.get, expected.map(_.error))
    val view    = View.of(plan)
    val failure = view.attemptLoad().left.toOption.get
    assertEquals(failure.issues, expected)
    assertEquals(
      failure.toString,
      "LoadErrors(routes[0].destination: decode failure at private[private-key] (expected number), port: missing)"
    )
    val rejected = intercept[RejectedLoad](view.load())
    assertEquals(rejected.issues, expected)
    assertEquals(rejected.errors, expected.map(_.error))
    assertEquals(reads, 8)
  }

  test("detailed fallback errors keep the field and omit dynamic keys and invalid values") {
    import scala.collection.immutable.VectorMap
    trait Prices[G[+_]] { def prices: G[VectorMap[String, Int]] }
    val input = ObjectValue(VectorMap("private-name" -> NumberValue(BigDecimal("1.2"))))
    var reads = Vector.empty[String]
    val store = source[F]("file") { keys => () =>
      reads ++= keys
      Right(Map("private-key" -> SourceValue(input)))
    }
    val decoder = mapOf(stringKey, int)
    val plan    = LoadPlan.of[Prices](new Prices[Load[F, FieldLoadError]] {
      def prices = store("absent").load(decoder).orElse(store("private-key").load(decoder))
    })
    val issues = plan.directDetailed()().left.toOption.get
    assertEquals(reads, Vector("absent", "private-key"))
    val error = FieldLoadError.Decode(
      SourceKey(store, "private-key"),
      DecodeError.Invalid("number is not a valid Int")
    )
    assertEquals(issues, Vector(LoadIssue(Some("prices"), error)))
    assertEquals(
      LoadErrors.fromIssues(issues).toString,
      "LoadErrors(prices: decode failure at file[private-key] (expected object, number is not a valid Int))"
    )
  }

  test("an unused sensitive fallback protects aliases across the plan but not another source") {
    trait Ports[G[+_]] {
      def port: G[Int]
      def protectedPort: G[Int]
      def other: G[Int]
    }
    val file       = source[F]("env")(_ => () => Right(number(7)))
    val otherFile  = source[F]("env")(_ => () => Right(number(8)))
    val reason     = DecodeError.Invalid("port must exceed 10")
    val restricted = int.emap[Int](_ => Left(reason))
    val plan       = LoadPlan.of[Ports](new Ports[Load[F, FieldLoadError]] {
      def port          = file("port").load(restricted)
      def protectedPort = file("port").load(int).orElse(file("port").sensitive.load(int))
      def other         = otherFile("port").load(restricted)
    })
    val issues = plan.directDetailed()().left.toOption.get
    assertEquals(
      issues.map(_.error),
      Vector(
        FieldLoadError.Decode(SourceKey(file, "port"), reason),
        FieldLoadError.Decode(SourceKey(otherFile, "port"), reason)
      )
    )
    assertEquals(
      issues.map(_.toString),
      Vector(
        "port: decode failure at env[port] (expected number)",
        "other: decode failure at env[port] (expected number, port must exceed 10)"
      )
    )
    assertEquals(
      issues.last.copy(field = Some("port")).toString,
      "port: decode failure at env[port]"
    )
  }

  test("sensitive invalid values retain their type while unavailable fallbacks hide causes") {
    val file     = source[F]("env")(_ => () => Right(number(7)))
    val cause    = new Exception("secret")
    val fallback = source[F]("database")(_ => () => Left(cause))
    val invalid  = int.emap[Int](_ => Left(DecodeError.Invalid("secret")))
    val decode   = LoadPlan.of[Port](new Port[Load[F, FieldLoadError]] {
      def port = file("port").sensitive.load(invalid)
    })
    assertEquals(
      View.of(decode).attemptLoad().left.toOption.get.toString,
      "LoadErrors(port: decode failure at env[port] (expected number))"
    )
    val unavailable = LoadPlan.of[Port](new Port[Load[F, FieldLoadError]] {
      def port = file("missing").load(int).orElse(fallback("PORT").sensitive.load(int))
    })
    val rejected = intercept[RejectedLoad](View.of(unavailable).load())
    assertEquals(
      rejected.errors,
      Vector(FieldLoadError.Unavailable(SourceKey(fallback, "PORT"), LoadCause(cause)))
    )
    assertEquals(
      rejected.getMessage,
      "the load was rejected: LoadErrors(port: unavailable at database[PORT])"
    )
  }

  test("an undeclared decoder error cannot disclose a message even if another field uses the key") {
    trait Ports[G[+_]] { def port: G[Int]; def custom: G[Int] }
    val file         = source[F]("env")(_ => () => Right(number(7)))
    val error        = FieldLoadError.Decode(SourceKey(file, "port"), DecodeError.Invalid("secret"))
    val customLoader = new Loader[F, FieldLoadError, Int, Boolean] {
      val declarations                                = Vector.empty
      val dependencies                                = Vector.empty
      def run(read: SourceReader[F])(using Access[F]) = () => LoadResult.Failed(error)
    }
    val plan = LoadPlan.of[Ports](new Ports[Load[F, FieldLoadError]] {
      def port   = file("port").load(int)
      def custom = customLoader
    })
    val issues = plan.directDetailed()().left.toOption.get
    assertEquals(issues, Vector(LoadIssue(Some("custom"), error)))
    assertEquals(issues.head.toString, "custom: decode failure at env[port]")
  }

  test("a program or validation failure has no declared field") {
    val program = LoadPlan.independent[Resolved, String, Int](Left(Vector("secret")))
    val checked =
      LoadPlan.independent[Resolved, Nothing, Int](Right(1)).validate(_ => Vector("secret"))
    val issues = Vector(LoadIssue(None, "secret"))
    assertEquals(program.directDetailed(), Left(issues))
    assertEquals(checked.directDetailed(), Left(issues))
    assertEquals(issues.head.toString, "validation failure")
  }

  test("a view reads its sources on every load, never before") {
    var current = number(1)
    var reads   = 0
    val a       = source[F]("a") { _ => () => reads += 1; Right(current) }
    val view    = View.of(LoadPlan.of[Port](new Port[Load[F, FieldLoadError]] {
      def port = a("port").load(int)
    }))
    val load = view.load
    assertEquals(reads, 0)
    assertEquals(load().port, 1)
    current = number(2)
    assertEquals(view.load().port, 2)
    assertEquals(view.map(_.port).load(), 2)
    assertEquals(reads, 3)
  }

  test("a rejected load is a RejectedLoad defect carrying the plan's errors") {
    final case class InvalidPort(value: Int)
    var current = number(-1)
    val a       = source[F]("a")(_ => () => Right(current))
    val plan    = LoadPlan
      .of[Port](new Port[Load[F, FieldLoadError]] { def port = a("port").load(int) })
      .validate[InvalidPort](loaded => Vector(InvalidPort(loaded.value.port)).filter(_.value < 0))
    val view     = View.of(plan)
    val rejected = intercept[RejectedLoad](view.load())
    assertEquals(rejected.errors, Vector(InvalidPort(-1)))
    assertEquals(rejected.getMessage, "the load was rejected: LoadErrors(validation failure)")
    assertEquals(view.map(_.port).attemptLoad().left.map(_.errors), Left(rejected.errors))
    current = Map.empty
    assertEquals(intercept[RejectedLoad](view.load()).errors, Vector(Missing("port")))
    current = number(5)
    assertEquals(view.load().port, 5)
  }

  test("a reloadable view runs its refresh before loading, also once narrowed") {
    var current   = number(1)
    var refreshes = 0
    val a         = source[F]("a")(_ => () => Right(current))
    val view      = ReloadableView(
      View.of(LoadPlan.of[Port](new Port[Load[F, FieldLoadError]] {
        def port = a("port").load(int)
      })),
      () => { refreshes += 1; current = number(refreshes + 10) }
    ).map(_.port)
    assertEquals(view.load(), 1)
    assertEquals(refreshes, 0)
    assertEquals(view.reload(), 11)
    assertEquals(view.load(), 11)
    assertEquals(refreshes, 1)
    assertEquals(view.attemptReload(), Right(12))
    assertEquals(view.attemptLoad(), Right(12))
  }

  test("sources are read in the order the plan first reads them, on every load") {
    trait Optional[G[+_]] { def port: G[Option[Int]] }
    val labels = Vector.tabulate(8)(index => s"source-$index")
    var log    = Vector.empty[String]
    val all  = labels.map(label => source[F](label) { _ => () => log :+= label; Right(Map.empty) })
    val view = View.of(LoadPlan.of[Optional](new Optional[Load[F, FieldLoadError]] {
      def port = all
        .map[Loader[F, FieldLoadError, Int, Boolean]](_("port").load(int))
        .reduceLeft(_.orElse(_))
        .optionalIfMissing
    }))
    view.load()
    view.load()
    assertEquals(log, labels ++ labels)
  }

  test("a source subclass cannot replace the label it renders") {
    val errors = compileErrors(
      """new Source[Resolved]("public") { def read(keys: Vector[String]) = Right(Map.empty); """ +
        """override val label = "secret" }"""
    )
    assert(errors.contains("final"), errors)
  }

  test("equal case-class sources stay distinct refs read separately") {
    final case class Store(name: String) extends Source[F](name) {
      var values: Map[String, SourceValue[Value]] = Map.empty
      def read(keys: Vector[String]): F[Either[Throwable, Map[String, SourceValue[Value]]]] =
        () => Right(values)
    }
    val (a, b) = (Store("same"), Store("same"))
    b.values = number(7)
    val plan = LoadPlan.of[Port](new Port[Load[F, FieldLoadError]] {
      def port: Loader[F, FieldLoadError, Int, Boolean] =
        a("port").load(int).orElse(b("port").load(int))
    })
    assertNotEquals[Source[?], Source[?]](a, b)
    assertEquals(View.of(plan).load().port, 7)
  }

  test(
    "failures and declarations render no throwable message, source state or write decoder, " +
      "including a null cause"
  ) {
    assertEquals(
      FieldLoadError.Unavailable(SourceKey(TestSources.ref("x"), "k"), LoadCause(null)).toString,
      "Unavailable(SourceKey(Source(x),k),null)"
    )
    assertEquals(
      LoadCause(new IllegalStateException("sentinel-secret")).toString,
      "java.lang.IllegalStateException"
    )
    val leakingSource = compileErrors(
      """new Source[Resolved]("pg") { def read(keys: Vector[String]) = Right(Map.empty); """ +
        """override def toString = "sentinel-secret" }"""
    )
    assert(leakingSource.contains("cannot override final member"), leakingSource)
    val leakingDecoder = new (Value => Either[DecodeError, String]) {
      def apply(value: Value) = Left(DecodeError.Invalid("unused"))
      override def toString   = "sentinel-secret"
    }
    val declarations = source[Resolved]("pg")(_ => Right(Map.empty))("pw")
      .load(Decoder.instance(StringType) { case value => leakingDecoder(value) })
      .declarations
    assertEquals(
      declarations.toString,
      "Vector(SourceDeclaration(SourceKey(Source(pg),pw),Decoder(string),false,true))"
    )
  }

  test("a loader that reads an undeclared key fails directly and through a view alike") {
    val hidden = source[F]("hidden")(_ => () => Right(number(1)))
    val sneaky = new Loader[F, Nothing, Int, Boolean] {
      val declarations                                = Vector.empty
      val dependencies                                = Vector.empty
      def run(read: SourceReader[F])(using Access[F]) =
        EvalAccess.map(read(hidden, "port"))(_ => LoadResult.NotFound(SourceKey(hidden, "port")))
    }
    val plan   = LoadPlan.of[Port](new Port[Load[F, Nothing]] { def port = sneaky })
    val direct = intercept[InvalidLoadPlan](plan.direct()())
    val viewed = intercept[InvalidLoadPlan](View.of(plan).load())
    assertEquals(direct.getMessage, viewed.getMessage)
    assert(direct.getMessage.contains("'port' of Source(hidden)"), direct.getMessage)
  }

  test("validation and decoder payloads stay out of diagnostics") {
    val secret  = new Object { override def toString = throw new AssertionError("rendered") }
    val source0 = source[F]("file")(_ => () => Right(Map.empty))
    val errors  = Vector(
      secret,
      FieldLoadError.Decode(SourceKey(source0, "private"), DecodeError.Invalid("sentinel")),
      new Exception("sentinel")
    )
    assertEquals(
      new RejectedLoad(errors).getMessage,
      "the load was rejected: LoadErrors(validation failure, decode failure, validation failure)"
    )
  }

}
