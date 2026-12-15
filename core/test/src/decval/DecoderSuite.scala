/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.time.LocalDate

import scala.collection.immutable.VectorMap

import munit.FunSuite

import TestModel.*

final class DecoderSuite extends FunSuite {

  enum Mode {

    case Enabled, Disabled

  }

  final case class Settings(
    name: String,
    enabled: Boolean,
    counts: Vector[Int],
    mode: Mode
  )

  private val mode = enumOf[Mode]

  private val settings = product[Settings](string, boolean, vector(int), mode)

  test("a sensitive fallback protects aliases of its source key but not a separate source") {
    trait Aliases[F[+_]] {
      def first: F[String]
      def alias: F[String]
      def other: F[String]
    }
    def input(text: String) = source[Resolved]("same")(_ =>
      Right(
        Map(
          "key" -> SourceValue(StringValue(text), Map("tag" -> "private"), Some("version"))
        )
      )
    )
    val a    = input("secret")
    val b    = input("public")
    val plan = LoadPlan.of[Aliases](new Aliases[DirectAccess.Loader] {
      def first = b("key").load(string).orElse(a("key").sensitive.load(string))
      def alias = a("key").load(string)
      def other = b("key").load(string)
    })
    val loaded  = plan.direct().toOption.get
    val visible = InspectedValue.Value(Recorded(StringValue("public")))
    val secret  = InspectedValue.Value(Recorded(StringValue("secret")))
    assertEquals(
      Inspection.safe(loaded).map(_.value),
      Vector(visible, InspectedValue.Redacted, visible)
    )
    assertEquals(
      Inspection.safe(loaded, Set("first")).map(_.value),
      Vector(visible, InspectedValue.Redacted, visible)
    )
    assertEquals(
      Inspection.safe(loaded, Set("alias")).map(_.value),
      Vector(visible, secret, visible)
    )
    assertEquals(plan.map(_.alias).direct().toOption.get.toString, "Loaded(fields=3)")
    assertEquals(loaded.resolutions(1).resolution.toString, "Resolution(<hidden>)")
  }

  test("an explicit ValueOf cannot turn a parameterized case into a singleton") {
    val errors = compileErrors("""
      enum Choice { case First; case Named(value: String) }
      given ValueOf[Choice.Named] = new ValueOf(Choice.Named("example"))
      enumOf[Choice]
    """)
    assert(errors.contains("Named takes parameters"), errors)
  }

  test("a vector decoder widens to a sequence-valued product field") {
    final case class Sequences(values: Seq[Int])
    val decoder = product[Sequences](Tuple1(vector(int)))
    assertEquals(
      decoder.decode(ObjectValue(VectorMap("values" -> ArrayValue(Vector(NumberValue(1)))))),
      Right(Sequences(Seq(1)))
    )
  }

  test("one text parser serves keys and text locations across models") {
    object other extends FlatModel
    val parse: TextDecoder[Int] = _.toIntOption.toRight(DecodeError.Invalid("int"))
    val first  = source[Resolved]("first")(_ => Right(Map("n" -> SourceValue(StringValue("7")))))
    val second =
      other.source[Resolved]("second")(_ => Right(Map("n" -> "7")))
    val a = first("n").load(string.emap(parse)).run((source, key) => source.lookup(key))
    val b = second("n").load(other.string.emap(parse)).run((source, key) => source.lookup(key))
    assertEquals(a.asInstanceOf[LoadResult.Found[?, Int]].value, 7)
    assertEquals(b.asInstanceOf[LoadResult.Found[?, Int]].value, 7)
    assertEquals(
      mapOf(parse, string).decode(ObjectValue(VectorMap("7" -> StringValue("seven")))),
      Right(VectorMap(7 -> "seven"))
    )
  }

  test("decodes structured values without trimming strings") {
    val encoded = ObjectValue(
      VectorMap(
        "first"  -> ArrayValue(Vector(StringValue(" padded "), StringValue(""))),
        "second" -> ArrayValue(Vector(StringValue("value")))
      )
    )
    assertEquals(
      mapOf(stringKey, vector(string)).decode(encoded),
      Right(VectorMap("first" -> Vector(" padded ", ""), "second" -> Vector("value")))
    )
  }

  test("rejects wrong and non-integral number types") {
    assertEquals(
      int.decode(StringValue("1")),
      Left(DecodeError.Expected("number", "string"))
    )
    assertEquals(
      int.decode(NumberValue(BigDecimal("1.5"))),
      Left(DecodeError.Invalid("number is not a valid Int"))
    )
  }

  test("supports typed object keys") {
    val decoder = mapOf(intKey, string)
    assertEquals(
      decoder.decode(ObjectValue(VectorMap("1" -> StringValue("one"), "2" -> StringValue("two")))),
      Right(VectorMap(1 -> "one", 2 -> "two"))
    )
    assert(decoder.decode(ObjectValue(VectorMap("bad" -> StringValue("value")))).isLeft)
    val one = StringValue("one")
    assertEquals(
      decoder.decode(ObjectValue(VectorMap("1" -> one, "01" -> one))),
      Left(DecodeError.Invalid("object contains duplicate keys"))
    )
    final case class Region(code: String)
    val regionKey: TextDecoder[Region] = code => Right(Region(code.toUpperCase))
    val regions                        = mapOf(regionKey, int)
    assertEquals(
      regions.decode(ObjectValue(VectorMap("eu" -> NumberValue(1)))),
      Right(VectorMap(Region("EU") -> 1))
    )
    assertEquals(
      regions.decode(ObjectValue(VectorMap("eu" -> NumberValue(1), "EU" -> NumberValue(2)))),
      Left(DecodeError.Invalid("object contains duplicate keys"))
    )
  }

  test("decodes ISO local dates and rejects invalid types and dates") {
    val decoder = isoLocalDate
    val leapDay = LocalDate.of(2024, 2, 29)

    assertEquals(decoder.decode(StringValue("2024-02-29")), Right(leapDay))
    Vector(
      LocalDate.of(10000, 1, 1) -> "+10000-01-01",
      LocalDate.of(-1, 12, 31)  -> "-0001-12-31"
    ).foreach { (date, text) =>
      assertEquals(decoder.decode(StringValue(text)), Right(date))
    }
    assertEquals(
      decoder.decode(NumberValue(20240229)),
      Left(DecodeError.Expected("string", "number"))
    )
    assertEquals(
      decoder.decode(StringValue("2026-02-29")),
      Left(DecodeError.Invalid("string is not a valid ISO local date"))
    )
    assertEquals(
      decoder.decode(StringValue("2024-2-29")),
      Left(DecodeError.Invalid("string is not a valid ISO local date"))
    )
  }

  test("deduplicates decoded array values into a set") {
    val decoder   = set(int)
    val canonical = ArrayValue(
      Vector(
        NumberValue(1),
        NumberValue(2),
        NumberValue(3)
      )
    )

    assertEquals(decoder.decode(canonical), Right(Set(1, 2, 3)))
    assertEquals(
      decoder.decode(
        ArrayValue(
          Vector(
            NumberValue(2),
            NumberValue(1),
            NumberValue(2)
          )
        )
      ),
      Right(Set(1, 2))
    )
    assertEquals(
      decoder.decode(StringValue("1,2")),
      Left(DecodeError.Expected("array", "string"))
    )
    assertEquals(
      decoder.decode(ArrayValue(Vector(NumberValue(1), StringValue("invalid")))),
      Left(DecodeError.At(DecodeSegment.Index(1), DecodeError.Expected("number", "string")))
    )
  }

  test("option declares the optional type and maps null to None") {
    val decoder = option(int)
    assertEquals(decoder.valueType, Optional(NumberType))
    assertEquals(decoder.decode(NullValue), Right(None))
    assertEquals(decoder.decode(NumberValue(1)), Right(Some(1)))
    assertEquals(decoder.decode(StringValue("1")), Left(DecodeError.Expected("number", "string")))
  }

  test("emap validates on top of an existing decoder and keeps its declared type") {
    final case class Port(value: Int)
    val port = int.emap(value =>
      Either.cond(
        value >= 1 && value <= 65535,
        Port(value),
        DecodeError.Invalid(s"port $value is outside 1..65535")
      )
    )
    assertEquals(port.valueType, NumberType)
    assertEquals(port.decode(NumberValue(8080)), Right(Port(8080)))
    assertEquals(
      port.decode(NumberValue(70000)),
      Left(DecodeError.Invalid("port 70000 is outside 1..65535"))
    )
    assertEquals(port.decode(StringValue("8080")), Left(DecodeError.Expected("number", "string")))
  }

  test("redacts sensitive values independent of source kind") {
    val token = FieldDeclaration(
      "token",
      Vector(TestSources.declaration.configMap("service.token", StringType, sensitive = true))
    )
    val label = FieldDeclaration(
      "label",
      Vector(TestSources.declaration.database("service.label", StringType))
    )
    val loaded = Loaded(
      (),
      Vector(
        ResolvedField(
          token,
          TestSources.resolution.ConfigMap("service.token", StringValue("sentinel-secret"))
        ),
        ResolvedField(
          label,
          TestSources.resolution.Database("service.label", StringValue("visible"), Map.empty)
        )
      )
    )

    assertEquals(
      Inspection.safe(loaded).map(_.value),
      Vector(InspectedValue.Redacted, InspectedValue.Value(Recorded(StringValue("visible"))))
    )
    assertEquals(
      Inspection.safe(loaded, Set("token")).map(_.value),
      Vector(
        InspectedValue.Value(Recorded(StringValue("sentinel-secret"))),
        InspectedValue.Value(Recorded(StringValue("visible")))
      )
    )
    assertEquals(
      Inspection.safe(loaded, Set("service.token", "unknown")).head.value,
      InspectedValue.Redacted
    )
    assert(!Inspection.safe(loaded).toString.contains("sentinel-secret"))
  }

  test("a key declared twice by one field is inspected with its strictest options") {
    val plain     = TestSources.declaration.configMap("service.token", StringType)
    val sensitive = TestSources.declaration.configMap("service.token", StringType, sensitive = true)
    val resolved = TestSources.resolution.ConfigMap("service.token", StringValue("sentinel-secret"))
    def inspect(declared: SourceDeclaration*)(readable: Set[String]) =
      Inspection
        .safe(
          Loaded((), Vector(ResolvedField(FieldDeclaration("token", declared.toVector), resolved))),
          readable
        )
        .map(_.value)

    assertEquals(inspect(plain, sensitive)(Set.empty), Vector(InspectedValue.Redacted))
    assertEquals(
      inspect(plain, sensitive)(Set("token")),
      Vector(InspectedValue.Value(Recorded(StringValue("sentinel-secret"))))
    )
    assertEquals(
      inspect(plain, plain.copy(recordValue = false))(Set("token")),
      Vector(InspectedValue.Unavailable)
    )
  }

  test("enumOf reports the parameterized case during compilation") {
    val errors = compileErrors("""
      enum Choice { case First; case Named(value: String) }
      enumOf[Choice]
    """)
    assert(errors.contains("enumOf requires singleton cases: Named takes parameters"), errors)
  }

  test("derives strict product and singleton enum codecs") {
    val value   = Settings("service", enabled = true, Vector(1, 2), Mode.Enabled)
    val decoder = settings
    val fields  = VectorMap[String, Value](
      "name"    -> StringValue("service"),
      "enabled" -> BooleanValue(true),
      "counts"  -> ArrayValue(Vector(NumberValue(1), NumberValue(2))),
      "mode"    -> StringValue("Enabled")
    )

    assertEquals(decoder.decode(ObjectValue(fields)), Right(value))
    assertEquals(mode.decode(StringValue("Disabled")), Right(Mode.Disabled))
    // The error names the accepted labels, never the configured value.
    assertEquals(
      mode.decode(StringValue("sentinel-secret")),
      Left(DecodeError.Invalid("string is not one of: Enabled, Disabled"))
    )

    def invalid(message: String) = Left(DecodeError.Invalid(message))
    val unknown                  = Vector("zeta" -> StringValue("x"), "alpha" -> StringValue("y"))
    assertEquals(
      decoder.decode(ObjectValue(fields ++ unknown)),
      invalid("object contains unknown fields")
    )
    assertEquals(
      decoder.decode(ObjectValue(fields.filterNot(field => Set("name", "mode")(field._1)))),
      invalid("object is missing fields: name, mode")
    )
    // Missing fields are reported before unknown ones.
    assertEquals(
      decoder.decode(ObjectValue(fields - "name" ++ unknown)),
      invalid("object is missing fields: name")
    )
    assertEquals(
      decoder.decode(ObjectValue(fields.updated("enabled", StringValue("yes")))),
      Left(
        DecodeError.At(DecodeSegment.Field("enabled"), DecodeError.Expected("boolean", "string"))
      )
    )
    assertEquals(
      decoder.decode(ObjectValue(fields.updated("mode", StringValue("Off")))),
      Left(
        DecodeError.At(
          DecodeSegment.Field("mode"),
          DecodeError.Invalid("string is not one of: Enabled, Disabled")
        )
      )
    )
  }

  test("a product accepts omitted optional members and still rejects bad input") {
    final case class Stop(code: String, platform: Option[Int])
    val decoder = product[Stop](string, option(int))
    val code    = VectorMap[String, Value]("code" -> StringValue("NRT"))
    assertEquals(decoder.decode(ObjectValue(code)), Right(Stop("NRT", None)))
    assertEquals(
      decoder.decode(ObjectValue(code.updated("platform", NullValue))),
      Right(Stop("NRT", None))
    )
    assertEquals(
      decoder.decode(ObjectValue(code.updated("platform", NumberValue(4)))),
      Right(Stop("NRT", Some(4)))
    )
    assertEquals(
      decoder.decode(ObjectValue(code.updated("platform", StringValue("4")))),
      Left(
        DecodeError.At(DecodeSegment.Field("platform"), DecodeError.Expected("number", "string"))
      )
    )
    assertEquals(
      decoder.decode(ObjectValue(VectorMap.empty)),
      Left(DecodeError.Invalid("object is missing fields: code"))
    )
    assertEquals(
      decoder.decode(ObjectValue(code.updated("platfrom", NumberValue(4)))),
      Left(DecodeError.Invalid("object contains unknown fields"))
    )
  }

  test("a nested product runs refinements on omitted members exactly as on null") {
    final case class Limits(max: Int)
    final case class Settings(limits: Limits)
    val limit                                  = option(int).emap(n => Right(n.getOrElse(10)))
    val limits                                 = product[Limits](Tuple1(limit))
    val decoder                                = product[Settings](Tuple1(limits))
    def read(fields: VectorMap[String, Value]) =
      decoder.decode(ObjectValue(VectorMap("limits" -> ObjectValue(fields))))

    assertEquals(read(VectorMap.empty), Right(Settings(Limits(10))))
    assertEquals(read(VectorMap("max" -> NullValue)), Right(Settings(Limits(10))))
    assertEquals(read(VectorMap("max" -> NumberValue(7))), Right(Settings(Limits(7))))
    assertEquals(
      decoder.decode(ObjectValue(VectorMap.empty)),
      Left(DecodeError.Invalid("object is missing fields: limits"))
    )
  }

  test("a model without the objects block has no product decoder") {
    val errors = compileErrors("""
      object noObjects extends Strings with BigDecimalNumbers
      final case class Pair(a: Int, b: Int)
      noObjects.product[Pair](noObjects.int, noObjects.int)
    """)
    assert(errors.contains("product"), errors)
  }

  test("a product decoder's field decoders are checked against the class") {
    final case class Pair(a: Int, b: String)
    val errors = compileErrors("product[Pair](int, int)")
    assert(errors.contains("Decoder[String]") || errors.contains("Required"), errors)
    assertEquals(
      product[Pair](int, string)
        .decode(ObjectValue(VectorMap("a" -> NumberValue(1), "b" -> StringValue("x")))),
      Right(Pair(1, "x"))
    )
  }

  test("a decoded map iterates in source order, beyond the size where Map reorders") {
    val keys = Vector("z", "y", "x", "w", "v", "u", "t")
    val obj  = ObjectValue(VectorMap.from(keys.map(key => key -> NumberValue(1))))
    val ordered: Decoder[VectorMap[String, Int]] = mapOf(stringKey, int)
    val widened: Decoder[Map[String, Int]]       = ordered
    assertEquals(ordered.decode(obj).map(_.keys.toVector), Right(keys))
    assertEquals(widened.decode(obj), ordered.decode(obj))
  }

}
