/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite

final class TypesafeConfigSourceSuite extends FunSuite {

  import typesafeHoconModel.*

  final case class Nullable(optional: Option[String], items: Vector[Option[Int]])

  private val nullable = product[Nullable](option(string), vector(option(int)))

  test("HOCON substitutions preserve text until a decoder explicitly parses it") {
    val snapshot = TypesafeConfigSource.parse("port = \"8080\"\nserver.port = ${port}").toOption.get
    val raw      =
      TypesafeConfigSource.read(snapshot, Vector("server.port")).toOption.get("server.port").value
    assertEquals(int.decode(raw), Left(DecodeError.Expected("number", "string")))
    assertEquals(string.emap(text(int)).decode(raw), Right(8080))
  }

  test("pure source conversion preserves present null and strings while omitting absent keys") {
    val input = TypesafeConfigSource
      .parse("""top=null, label=" padded ", nested { optional=null, items=[null,2] }""")
      .toOption
      .get
    val values =
      TypesafeConfigSource.read(input, Vector("top", "label", "nested", "missing")).toOption.get
    assertEquals(values("top").value, NullValue)
    assertEquals(values("label").value, StringValue(" padded "))
    assert(!values.contains("missing"))
    assertEquals(
      nullable.decode(values("nested").value),
      Right(Nullable(None, Vector(None, Some(2))))
    )
  }

  test("the model's text decoders read scalars; a custom text decoder is a function") {
    assertEquals(text(int)("42"), Right(42))
    assertEquals(text(string)(" padded "), Right(" padded "))
    val csv: TextDecoder[Vector[String]] = text => Right(text.split(",", -1).toVector)
    assertEquals(csv("a,b"), Right(Vector("a", "b")))
  }

  object doublesHocon
      extends Strings
      with DoubleNumbers
      with Booleans
      with Nulls
      with Arrays
      with Objects
      with TypesafeHoconParsing

  test("numbers keep their source text, so the model's number block decides precision") {
    val texts = Vector("0.12345678901234567890123", "100.50", "1e2", "-1e400", "9007199254740993")
    val snapshot = TypesafeConfigSource
      .parse(texts.zipWithIndex.map((text, i) => s"n$i = $text").mkString("\n"))
      .toOption
      .get
    val values = TypesafeConfigSource.read(snapshot, texts.indices.map(i => s"n$i").toVector)
    assertEquals(
      texts.indices.map(i => values.toOption.get(s"n$i").value).map {
        case NumberValue(number) => number.toString
        case other               => other.toString
      },
      texts.map(BigDecimal(_).toString)
    )
    val small = doublesHocon.TypesafeConfigSource.parse("x = 0.5").toOption.get
    assertEquals(
      doublesHocon.TypesafeConfigSource.read(small, Vector("x")).toOption.get("x").value,
      doublesHocon.NumberValue(0.5)
    )
    val huge = doublesHocon.TypesafeConfigSource.parse("x = 1e400").toOption.get
    assert(
      doublesHocon.TypesafeConfigSource
        .read(huge, Vector("x"))
        .left
        .exists(_.isInstanceOf[NumberFormatException])
    )
  }

  test("deeply nested text fails to parse instead of overflowing the stack") {
    val depth = 100000
    assert(TypesafeConfigSource.parse("a = " + "[" * depth + "]" * depth).isLeft)
    assert(TypesafeConfigSource.parse("a = " + "[" * 100 + "]" * 100).isRight)
  }

  test("a key that is not a HOCON path is absent and does not fail the rest of its batch") {
    import EvalAccess.given
    trait Server[F[+_]] { def port: F[Int]; def name: F[Option[String]] }
    val snapshot = TypesafeConfigSource.parse("server { port = 8080 }").toOption.get
    assertEquals(
      TypesafeConfigSource.read(snapshot, Vector("server.port", "server..name", "")),
      Right(Map("server.port" -> SourceValue[Value](NumberValue(8080))))
    )
    val source = TypesafeConfigSource.source[EvalAccess.Effect]("hocon", snapshot)
    val plan   = LoadPlan.of[Server](new Server[EvalAccess.Loader] {
      def port = source("server.port").load(int)
      def name = source("server..name").load(string).optionalIfMissing
    })
    assertEquals(
      plan.direct()().map(_.value).map(s => (s.port, s.name)),
      Right((8080, None))
    )
  }

  test("generic text sources decode text on every view load without an effect adapter") {
    import EvalAccess.given
    type F[A] = EvalAccess.Effect[A]
    trait Values[G[+_]] { def count: G[Int]; def labels: G[Vector[String]] }
    var values   = Map("count" -> "42", "labels" -> "a,b")
    val physical = source[F]("text")(_ =>
      () => Right(values.view.mapValues(v => SourceValue(StringValue(v))).toMap)
    )
    val csv: TextDecoder[Vector[String]] = v => Right(v.split(",").toVector)
    val plan                             = LoadPlan.of[Values](new Values[Load[F, FieldLoadError]] {
      def count: Loader[F, FieldLoadError, Int, Boolean] =
        physical("count").load(string.emap(text(int)))
      def labels: Loader[F, FieldLoadError, Vector[String], Boolean] =
        physical("labels").load(string.emap(csv))
    })
    val view = View.of(plan)
    assertEquals(view.load().count, 42)
    values = Map("count" -> "99", "labels" -> "c,d")
    val loaded = view.load()
    assertEquals((loaded.count, loaded.labels), (99, Vector("c", "d")))
  }

  test("a HOCON snapshot feeds a loader through the model's source") {
    val snapshot =
      TypesafeConfigSource.parse("""server { port = 8080, tags = [a, b] }""").toOption.get
    val source = TypesafeConfigSource.source[Resolved]("hocon", snapshot)
    assertEquals(
      source("server.port").load(int).run(((source, key) => source.lookup(key))) match {
        case LoadResult.Found(value, _) => value
        case other                      => other
      },
      8080
    )
    assertEquals(
      source("server.tags").load(vector(string)).run(((source, key) => source.lookup(key))) match {
        case LoadResult.Found(value, _) => value
        case other                      => other
      },
      Vector("a", "b")
    )
  }

}
