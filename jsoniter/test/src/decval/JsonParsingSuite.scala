/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import scala.collection.immutable.VectorMap

import munit.FunSuite

final class JsonParsingSuite extends FunSuite {

  import jsoniterJsonModel.*

  test("parses every value kind, nested, with whitespace") {
    assertEquals(
      parseJson(
        """ { "a" : [ 1 , -2.5e3 , true , false , null , "x" ] , "b" : { } , "c" : [ ] } """
      ),
      Right(
        ObjectValue(
          VectorMap(
            "a" -> ArrayValue(
              Vector(
                NumberValue(1),
                NumberValue(BigDecimal("-2.5e3")),
                BooleanValue(true),
                BooleanValue(false),
                NullValue,
                StringValue("x")
              )
            ),
            "b" -> ObjectValue(VectorMap.empty),
            "c" -> ArrayValue(Vector.empty)
          )
        )
      )
    )
  }

  test("hands the number lexeme to the number block, so BigDecimal keeps every digit") {
    assertEquals(
      parseJson("12345678901234567890.12345678901234567890"),
      Right(NumberValue(BigDecimal("12345678901234567890.12345678901234567890")))
    )
    assertEquals(parseJson("0"), Right(NumberValue(0)))
    assertEquals(parseJson("-0.0"), Right(NumberValue(BigDecimal("-0.0"))))
    assertEquals(parseJson("1E2"), Right(NumberValue(BigDecimal("1E2"))))
    object doubles
        extends Strings
        with DoubleNumbers
        with Booleans
        with Nulls
        with Arrays
        with Objects
        with JsoniterJsonParsing
    assertEquals(
      doubles.parseJson("12345678901234567890"),
      Right(doubles.NumberValue(BigDecimal(1.2345678901234567e19)))
    )
  }

  test("decodes string escapes including unicode") {
    assertEquals(
      parseJson("\"a\\\"b\\\\c\\/d\\b\\f\\n\\r\\t\\u00e9\\ud83d\\ude00\""),
      Right(StringValue("a\"b\\c/d\b\f\n\r\t\u00e9\ud83d\ude00"))
    )
    assertEquals(parseJson("\" padded \""), Right(StringValue(" padded ")))
  }

  test("rejects a key repeated in one object, with an offset and without echoing it") {
    Vector("""{"k":1,"k":2}""", """{"a":{"sentinel":1,"b":0,"sentinel":2}}""").foreach { text =>
      parseJson(text) match {
        case Left(DecodeError.Invalid(message)) =>
          assert(message.contains("duplicate key") && message.contains("offset"), message)
          assert(!message.contains("sentinel"), message)
        case other => fail(s"$text parsed as $other")
      }
    }
    assert(parseJson("""{"a":{"k":1},"b":{"k":2}}""").isRight)
    // A path through a repeated key has no single value, so the document is malformed.
    val source =
      documentSource[Resolved]("flags.json")(Right("""{"ui":{"dark":true},"ui":{"dark":false}}"""))
    source("ui.dark").load(boolean).run(((source, key) => source.lookup(key))) match {
      case LoadResult.Failed(FieldLoadError.Unavailable(_, cause)) =>
        assert(cause.throwable.isInstanceOf[MalformedJsonDocument], cause.throwable.toString)
      case other => fail(s"unexpected $other")
    }
  }

  test("rejects what RFC 8259 rejects, with an offset and without echoing the input") {
    val invalid = Vector(
      "",
      "null trailing",
      "{optional:null}",
      "[1,]",
      "[1 2]",
      "{\"a\":1 \"b\":2}",
      "{\"a\" 1}",
      "01",
      "1.",
      "1e",
      "-",
      "\"unterminated",
      "\"tab\there\"",
      "\"\\x\"",
      "\"\\u12\"",
      "\"\\uzzzz\"",
      "tru",
      "'single'",
      "NaN",
      "Infinity",
      "// comment\n1"
    )
    invalid.foreach { text =>
      parseJson(text) match {
        case Left(DecodeError.Invalid(message)) =>
          assert(message.contains("offset"), s"$text -> $message")
        case other => fail(s"$text parsed as $other")
      }
    }
    val leaking = parseJson("""{"key": sentinel-secret}""")
    assert(leaking.isLeft)
    assert(!leaking.toString.contains("sentinel"), leaking.toString)
    assert(parseJson("01").left.exists(_.toString.contains("illegal number")))
  }

  test("bounds nesting depth instead of overflowing the stack") {
    assert(
      parseJson("[" * 200 + "]" * 200).left.exists(_.toString.contains("depth limit exceeded"))
    )
    assert(parseJson("[" * 128 + "]" * 128).isRight)
    assert(parseJson("[" * 129 + "]" * 129).isLeft)
    assert(parseJson("{\"a\":" * 129 + "1" + "}" * 129).isLeft)
  }

  test("renders compact JSON and round-trips") {
    val text  = """{"a":[1,-2.5E+3,true,false,null,"x\"y"],"b":{},"c":[]}"""
    val value = parseJson(text).toOption.get
    assertEquals(renderJson(value), text)
    assertEquals(parseJson(renderJson(value)), Right(value))
  }

  test("fromText parses structured types through the parser and scalars through their blocks") {
    assertEquals(
      fromText("[1,2]", ArrayType),
      Right(ArrayValue(Vector(NumberValue(1), NumberValue(2))))
    )
    assertEquals(
      fromText("""{"a":"b"}""", ObjectType),
      Right(ObjectValue(VectorMap("a" -> StringValue("b"))))
    )
    assert(fromText("[unquoted]", ArrayType).isLeft)
    assertEquals(fromText("8080", NumberType), Right(NumberValue(8080)))
    assertEquals(fromText("\"quoted\"", StringType), Right(StringValue("\"quoted\"")))
    assertEquals(fromText("7", Optional(NumberType)), Right(NumberValue(7)))
  }

  test("the text form of a decoder reads a value of the decoder's declared type") {
    assertEquals(text(int)("42"), Right(42))
    assertEquals(text(vector(int))("[1,2]"), Right(Vector(1, 2)))
    assert(text(vector(string))("[unquoted]").isLeft)
  }

  test("lookup walks dotted paths and documentSource reads one document per batch") {
    val root =
      parseJson("""{"ui":{"darkMode":true,"theme":{"name":"dusk"}},"list":[1]}""").toOption.get
    assertEquals(lookup(root, "ui.darkMode"), Some(BooleanValue(true)))
    assertEquals(lookup(root, "ui.theme.name"), Some(StringValue("dusk")))
    assertEquals(lookup(root, "ui.missing"), None)
    assertEquals(lookup(root, "list.0"), None)
    // A trailing dot names an empty member; it never aliases the parent.
    val empty = parseJson("""{"a":{"":"inner","x":"x"},"b":"leaf","":{"":"nested"}}""").toOption.get
    assertEquals(lookup(empty, "a."), Some(StringValue("inner")))
    assertEquals(lookup(empty, "."), Some(StringValue("nested")))
    assertEquals(lookup(empty, "b."), None)
    // The entirely empty path names nothing; it is not the root's empty member.
    assertEquals(lookup(empty, ""), None)
    var document = """{"ui":{"darkMode":true},"rollout":{"percent":10}}"""
    var reads    = 0
    val source   = documentSource[Resolved]("flags.json") { reads += 1; Right(document) }
    val plan     = source("ui.darkMode").load(boolean)
    assertEquals(
      plan.run(((source, key) => source.lookup(key))) match {
        case LoadResult.Found(value, _) => value; case other => other
      },
      true
    )
    assertEquals(
      source("rollout.percent").load(int).run(((source, key) => source.lookup(key))) match {
        case LoadResult.Found(value, _) => value; case other => other
      },
      10
    )
    assertEquals(reads, 2)
    document = """{"ui": sentinel-secret}"""
    plan.run(((source, key) => source.lookup(key))) match {
      case LoadResult.Failed(FieldLoadError.Unavailable(_, cause)) =>
        assert(cause.throwable.isInstanceOf[MalformedJsonDocument])
        assert(!cause.throwable.getMessage.contains("sentinel"), cause.throwable.getMessage)
      case other => fail(s"unexpected $other")
    }
  }

  test("a flat model reads JSON embedded in a text value once the parser is mixed in") {
    object richFlat extends FlatModel with Nulls with Arrays with Objects with JsoniterJsonParsing
    val embedded =
      richFlat.source[Resolved]("env")(_ => Right(Map("ports" -> "[1, 2]")))
    assertEquals(
      embedded("ports")
        .load(richFlat.vector(richFlat.int))
        .run(((source, key) => source.lookup(key))) match {
        case LoadResult.Found(value, _) => value
        case other                      => other
      },
      Vector(1, 2)
    )
    object noParser extends FlatModel with Nulls with Arrays with Objects
    assertEquals(
      noParser.fromText("[1, 2]", noParser.ArrayType),
      Left(DecodeError.Invalid("no block reads array from text"))
    )
  }

  test("text for an array or object type must parse to that kind") {
    assertEquals(fromText("42", ArrayType), Left(DecodeError.Invalid("text is not a valid array")))
    assertEquals(
      fromText("[1]", ObjectType),
      Left(DecodeError.Invalid("text is not a valid object"))
    )
    assertEquals(
      fromText("null", ArrayType),
      Left(DecodeError.Invalid("text is not a valid array"))
    )
    assertEquals(fromText("[1]", ArrayType), Right(ArrayValue(Vector(NumberValue(1)))))
  }

}
