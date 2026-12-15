/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite

/**
 * One blueprint field over sources of different models: the point of the model-independent algebra.
 */
final class CrossModelSuite extends FunSuite {

  object env extends FlatModel

  object file extends JsonModel

  trait Port[F[+_]] { def port: F[Int] }

  private var envMap = Map("SERVER_PORT" -> "8080")

  private val fileMap: Map[String, file.Value] = Map("server.port" -> file.NumberValue(9090))

  private val envSource = env.source[Resolved]("env")(keys =>
    Right(keys.flatMap(key => envMap.get(key).map(key -> _)).toMap)
  )

  private val fileSource = file.source[Resolved]("file")(keys =>
    Right(keys.flatMap(key => fileMap.get(key).map(key -> SourceValue(_))).toMap)
  )

  private val port: Loader[Resolved, FieldLoadError, Int, Boolean] =
    envSource("SERVER_PORT").load(env.int).orElse(fileSource("server.port").load(file.int))

  private val plan = LoadPlan.of[Port](new Port[Load[Resolved, FieldLoadError]] {
    def port: Loader[Resolved, FieldLoadError, Int, Boolean] = CrossModelSuite.this.port
  })

  test("reads the flat source first and records the parsed value in the flat model") {
    envMap = Map("SERVER_PORT" -> "8080")
    val loaded = plan.direct().toOption.get
    assertEquals(loaded.value.port, 8080)
    val recorded = loaded.resolutions.head.resolution.value.get
    assertEquals(env.recorded(recorded), Some(env.NumberValue(8080)))
    assertEquals(file.recorded(recorded), None)
    assertEquals(
      Inspection.safe(loaded).map(_.value),
      Vector(InspectedValue.Value(env.Recorded(env.NumberValue(8080))))
    )
    assertEquals(recorded.toString, "Recorded(<hidden>)")
    assertEquals(recorded.render, "8080")
  }

  test("falls through to the json source on NotFound and records in the json model") {
    envMap = Map.empty
    val loaded = plan.direct().toOption.get
    assertEquals(loaded.value.port, 9090)
    val recorded = loaded.resolutions.head.resolution.value.get
    assertEquals(file.recorded(recorded), Some(file.NumberValue(9090)))
    assertEquals(env.recorded(recorded), None)
  }

  test("a flat value that fails to parse or decode is a failure, not a fall-through") {
    envMap = Map("SERVER_PORT" -> "abc")
    assertEquals(
      plan.direct(),
      Left(
        Vector(
          FieldLoadError.Decode(
            SourceKey(envSource, "SERVER_PORT"),
            DecodeError.Invalid("text is not a valid number")
          )
        )
      )
    )
    envMap = Map("SERVER_PORT" -> "1.5")
    assertEquals(
      plan.direct(),
      Left(
        Vector(
          FieldLoadError.Decode(
            SourceKey(envSource, "SERVER_PORT"),
            DecodeError.Invalid("number is not a valid Int")
          )
        )
      )
    )
  }

  test("declarations carry each model's decoder and reject the other model's") {
    val declarations = port.declarations
    assertEquals(declarations.map(_.source.ref), Vector[Source[?]](envSource, fileSource))
    assertEquals(env.decoder(declarations(0)).map(_.valueType), Some(env.NumberType))
    assertEquals(file.decoder(declarations(0)), None)
    assertEquals(file.decoder(declarations(1)).map(_.valueType), Some(file.NumberType))
    assertEquals(env.decoder(declarations(1)), None)
  }

  test("same-shaped records and declarations from different models are not equal") {
    val first  = envSource("SERVER_PORT").load(env.int)
    val second = envSource("SERVER_PORT").load(env.int)
    assertEquals(first.declarations, first.declarations)
    assertNotEquals(first.declarations, second.declarations)
    assertNotEquals[ValueModel#Recorded, ValueModel#Recorded](
      env.Recorded(env.NumberValue(1)),
      file.Recorded(file.NumberValue(1))
    )
    assertEquals(env.Recorded(env.NumberValue(1)), env.Recorded(env.NumberValue(1)))
    // A decoder is equal only to itself, so declarations compare by the loader that made them.
    val location                           = SourceKey(TestSources.ref("x"), "k")
    val accept: Any => Right[Nothing, Any] = Right(_)
    val decoding                           = new env.Decoder(env.NumberType, accept)
    assertEquals(
      SourceDeclaration(location, decoding, false, true),
      SourceDeclaration(location, decoding, false, true)
    )
    assertNotEquals(
      SourceDeclaration(location, decoding, false, true),
      SourceDeclaration(location, new file.Decoder(file.NumberType, accept), false, true)
    )
    assertNotEquals(decoding, new env.Decoder(env.NumberType, accept))
    assertEquals(file.decoder(SourceDeclaration(location, decoding, false, true)), None)
  }

  test("the json model does not coerce text: a quoted number is a type mismatch") {
    val quoted =
      file.source[Resolved]("quoted")(_ =>
        Right(Map("port" -> SourceValue(file.StringValue("8080"))))
      )
    assertEquals(
      quoted("port").load(file.int).run(((source, key) => source.lookup(key))),
      LoadResult.Failed(
        FieldLoadError.Decode(SourceKey(quoted, "port"), DecodeError.Expected("number", "string"))
      )
    )
  }

  test("structured text needs a parser implementation; core ships only the interface") {
    object noText extends Strings with BigDecimalNumbers with Arrays
    assertEquals(
      noText.fromText("[1,2]", noText.ArrayType),
      Left(DecodeError.Invalid("no block reads array from text"))
    )
    assertEquals(
      file.fromText("[1,2]", file.ArrayType),
      Left(DecodeError.Invalid("no block reads array from text"))
    )
    val errors = compileErrors("object unimplemented extends JsonModel with JsonParsing")
    assert(errors.contains("parseJson"), errors)
  }

  test("a decoder block declared once works in every model it is mixed into") {
    final case class Port(value: Int)
    trait PortDecoder extends ValueModel { this: Numbers =>
      given port: Decoder[Port] =
        int.emap(value =>
          Either.cond(
            value >= 1 && value <= 65535,
            Port(value),
            DecodeError.Invalid(s"port $value is outside 1..65535")
          )
        )
    }
    object envPorts    extends FlatModel with PortDecoder
    object filePorts   extends JsonModel with PortDecoder
    object doublePorts extends Strings with DoubleNumbers with PortDecoder

    assertEquals(envPorts.port.decode(envPorts.NumberValue(80)), Right(Port(80)))
    assertEquals(filePorts.port.decode(filePorts.NumberValue(80)), Right(Port(80)))
    assertEquals(doublePorts.port.decode(doublePorts.NumberValue(80)), Right(Port(80)))
    assertEquals(
      doublePorts.port.decode(doublePorts.NumberValue(0)),
      Left(DecodeError.Invalid("port 0 is outside 1..65535"))
    )
    // Rounded to a double, so digits beyond its precision are lost.
    assertEquals(
      doublePorts.NumberValue(BigDecimal("0.1000000000000000000001")).toBigDecimal,
      BigDecimal(0.1)
    )
  }

  test("a synchronous source reads at Resolved and its failure becomes Unavailable") {
    val sync = file.source[Resolved]("sync")(keys =>
      Right(keys.map(key => key -> SourceValue(file.NumberValue(1))).toMap)
    )
    assertEquals(
      sync("k").load(file.int).run(((source, key) => source.lookup(key))) match {
        case LoadResult.Found(value, _) => value; case other => other
      },
      1
    )
    val failing =
      file.source[Resolved]("down")(_ => Left(new IllegalStateException("sentinel-secret")))
    failing("k").load(file.int).run(((source, key) => source.lookup(key))) match {
      case LoadResult.Failed(FieldLoadError.Unavailable(SourceKey(ref, "k"), cause)) =>
        assert(ref eq failing)
        assertEquals(cause.toString, "java.lang.IllegalStateException")
      case other => fail(s"unexpected $other")
    }
  }

  test("substituting a block is a compile error, not a silent override") {
    val errors = compileErrors("object both extends JsonModel with DoubleNumbers")
    assert(errors.contains("inherits conflicting members"), errors)
  }

  test("a value case without its type, or a type case without its name, is a compile error") {
    val unbounded = compileErrors("""
      trait Untyped extends ValueModel {
        final case class RawValue(raw: String)
        type Value >: RawValue
      }
    """)
    assert(unbounded.contains("overriding type Value"), unbounded)
    val untyped = compileErrors("""
      trait Untyped extends ValueModel {
        final case class RawValue(raw: String)
        type Value >: RawValue <: ValueCase
      }
      object raw extends JsonModel with Untyped
    """)
    assert(untyped.nonEmpty, untyped)
    val unnamed = compileErrors("""
      trait Unnamed extends ValueModel {
        case object RawType
        type ValueType >: RawType.type <: TypeCase
      }
      object raw extends JsonModel with Unnamed
    """)
    assert(unnamed.contains("conflicting bounds"), unnamed)
  }

  test("double numbers stay finite and read text with the decimal grammar") {
    object doubles extends Strings with DoubleNumbers
    val huge = doubles.NumberValue(BigDecimal("1e400"))
    assertEquals(doubles.bigDecimal.decode(huge), Right(BigDecimal(Double.MaxValue)))
    assertEquals(
      doubles.int.decode(huge),
      Left(DecodeError.Invalid("number is not a valid Int"))
    )
    assertEquals(
      doubles.bigDecimal.decode(doubles.NumberValue(BigDecimal("-1e400"))),
      Right(BigDecimal(-Double.MaxValue))
    )
    val invalid = Left(DecodeError.Invalid("text is not a valid number"))
    Vector("1e400", "NaN", "Infinity", "1d", " 1").foreach { text =>
      assertEquals(doubles.fromText(text, doubles.NumberType), invalid, text)
      assertEquals(file.fromText(text, file.NumberType).isLeft, text != "1e400", text)
    }
    assertEquals(doubles.fromText("2.5", doubles.NumberType), Right(doubles.NumberValue(2.5)))
    // The representation is private, so no generic route (a mirror, `fromProduct`) builds one.
    val mirror = compileErrors("summon[scala.deriving.Mirror.ProductOf[doubles.DoubleValue]]")
    assert(mirror.contains("DoubleValue"), mirror)
  }

  test("a flat model can still read source entries with metadata") {
    val entry = SourceValue(env.StringValue("8080"), Map("region" -> "east"), Some("1"))
    val raw   = env.source[Resolved]("raw")(batch = _ => Right(Map("SERVER_PORT" -> entry)))
    assertEquals(raw.read(Vector("SERVER_PORT")), Right(Map("SERVER_PORT" -> entry)))
  }

  test("one field can use a different literal key at each location") {
    val key                                = "custom-Port"
    def load(entries: Map[String, String]) = {
      val exact = env.source[Resolved]("env") { keys =>
        assertEquals(keys, Vector(key))
        Right(entries)
      }
      val loader = exact(key).load(env.int).orElse(fileSource("server.port").load(file.int))
      assertEquals(loader.declarations.map(_.source.key), Vector(key, "server.port"))
      loader.run((source, name) => source.lookup(name)) match {
        case LoadResult.Found(value, resolution) => (value, resolution.source.key)
        case other                               => fail(other.toString)
      }
    }
    assertEquals(load(Map(key -> "8080")), (8080, key))
    assertEquals(load(Map.empty), (9090, "server.port"))
  }

  test("blocks initialize in any mix order, so a decoder built on another block is never null") {
    object reversed extends JavaTime with Bytes with DoubleNumbers with Strings
    import reversed.*
    assertEquals(
      isoLocalDate.decode(StringValue("2024-02-29")),
      Right(java.time.LocalDate.of(2024, 2, 29))
    )
    assertEquals(double.decode(NumberValue(BigDecimal("1.5"))), Right(1.5))
  }

  test("a flat source has no null: the text null is the inner type, and absence is an unset key") {
    object flatWithNulls extends FlatModel with Nulls
    import flatWithNulls.*
    val env = source[Resolved]("env")(keys =>
      Right(Map("nickname" -> "null", "port" -> "null").filter((key, _) => keys.contains(key)))
    )
    def load[A](loader: Loader[Resolved, FieldLoadError, A, Boolean]) =
      loader.run((source, key) => source.lookup(key)) match {
        case LoadResult.Found(value, _) => Right(value)
        case other                      => Left(other)
      }
    assertEquals(load(env("nickname").load(option(string))), Right(Some("null")))
    assert(load(env("port").load(option(int))).isLeft)
    assertEquals(load(env("unset").load(int).optionalIfMissing), Right(None))
  }

}
