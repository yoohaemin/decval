/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import java.nio.charset.StandardCharsets

import scala.collection.immutable.VectorMap

import com.github.plokhotnyuk.jsoniter_scala.core.*

/**
 * `JsonParsing` over jsoniter-scala-core: `object file extends JsonModel with JsoniterJsonParsing`.
 * Strict RFC 8259 with a nesting limit (`maxJsonDepth`) and no duplicate keys; numbers reach the
 * model as their original lexeme; errors carry an offset but never the input.
 */
trait JsoniterJsonParsing extends JsonParsing {
  this: Strings & Numbers & Booleans & Nulls & Arrays & Objects =>

  /**
   * Parses one JSON value. Errors carry an offset but never the input; nesting beyond
   * `maxJsonDepth` and repeated keys are errors.
   */
  def parseJson(text: String): Either[DecodeError, Value] =
    try Right(readFromString(text, readerConfig)(using codec))
    catch {
      case error: JsonReaderException => Left(DecodeError.Invalid(error.getMessage))
    }

  // Walks a dotted path through nested objects, empty segments included; the entirely empty path
  // names nothing.
  private[decval] def lookup(root: Value, path: String): Option[Value] =
    path.split("\\.", -1).foldLeft(Option.when(path.nonEmpty)(root)) { (current, segment) =>
      current.flatMap {
        case ObjectValue(fields) => fields.get(segment)
        case _                   => None
      }
    }

  /**
   * A source over one JSON document, re-read on every batch; keys are dotted paths. A malformed
   * document makes the source unavailable.
   */
  def documentSource[F[+_]](
    label: String
  )(document: => F[Either[Throwable, String]])(using F: Access[F]): Source[F] =
    source(label) { keys =>
      F.map(document)(_.flatMap { text =>
        parseJson(text).left
          .map(error => new MalformedJsonDocument(error.toString))
          .map(root => keys.flatMap(key => lookup(root, key).map(key -> SourceValue(_))).toMap)
      })
    }

  /**
   * Compact JSON text for a value of this model.
   */
  def renderJson(value: Value): String = writeToString(value)(using codec)

  /**
   * Deepest array/object nesting accepted, so hostile text fails instead of overflowing the stack.
   */
  protected def maxJsonDepth: Int = 128

  /**
   * Rendering for a case the six standard blocks do not cover; override in a model that adds one.
   */
  protected def renderExtra(value: Value, out: JsonWriter): Unit =
    throw new IllegalArgumentException(s"no JSON rendering for ${value.valueType}")

  private object codec extends JsonValueCodec[Value] {

    def nullValue: Value = NullValue

    def decodeValue(in: JsonReader, default: Value): Value = decode(in, 0)

    private def decode(in: JsonReader, depth: Int): Value =
      in.nextToken().toChar match {
        case '"' =>
          in.rollbackToken()
          StringValue(in.readString(null))
        case 't' | 'f' =>
          in.rollbackToken()
          BooleanValue(in.readBoolean())
        case 'n' =>
          in.readNullOrError(NullValue, "expected JSON value")
        case '[' =>
          if (depth >= maxJsonDepth) in.decodeError("depth limit exceeded")
          val values = Vector.newBuilder[Value]
          if (!in.isNextToken(']')) {
            in.rollbackToken()
            while ({ values += decode(in, depth + 1); in.isNextToken(',') }) ()
            if (!in.isCurrentToken(']')) in.arrayEndOrCommaError()
          }
          ArrayValue(values.result())
        case '{' =>
          if (depth >= maxJsonDepth) in.decodeError("depth limit exceeded")
          var fields = VectorMap.empty[String, Value]
          if (!in.isNextToken('}')) {
            in.rollbackToken()
            while ({
              val key = in.readKeyAsString()
              if (fields.contains(key)) in.decodeError("duplicate key")
              fields = fields.updated(key, decode(in, depth + 1))
              in.isNextToken(',')
            }) ()
            if (!in.isCurrentToken('}')) in.objectEndOrCommaError()
          }
          ObjectValue(fields)
        case char if char == '-' || (char >= '0' && char <= '9') =>
          in.rollbackToken()
          // The lexeme, not a parsed number, so precision follows the model's number block.
          val lexeme = new String(in.readRawValAsBytes(), StandardCharsets.UTF_8)
          if (!numberLexeme.matches(lexeme)) in.decodeError("illegal number")
          number(lexeme).fold(in.decodeError, identity)
        case _ =>
          in.decodeError("expected JSON value")
      }

    def encodeValue(value: Value, out: JsonWriter): Unit = value match {
      case StringValue(text)   => out.writeVal(text)
      case number: NumberValue => out.writeVal(number.toBigDecimal)
      case BooleanValue(flag)  => out.writeVal(flag)
      case NullValue           => out.writeNull()
      case ArrayValue(values)  =>
        out.writeArrayStart()
        values.foreach(encodeValue(_, out))
        out.writeArrayEnd()
      case ObjectValue(fields) =>
        out.writeObjectStart()
        fields.foreach { (key, fieldValue) =>
          out.writeKey(key)
          encodeValue(fieldValue, out)
        }
        out.writeObjectEnd()
      case other => renderExtra(other, out)
    }

  }

}

/**
 * The document a `documentSource` read is not valid JSON; the message carries an offset, never the
 * text.
 */
final class MalformedJsonDocument(message: String) extends RuntimeException(message)

// No hex dump of the surrounding input: a parse error must not leak a value.
private val readerConfig: ReaderConfig = ReaderConfig.withAppendHexDumpToParseException(false)

private val numberLexeme = "-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?".r

/**
 * The JSON model with jsoniter parsing, ready to use:
 * `jsoniterJsonModel.documentSource(label)(text)`.
 */
object jsoniterJsonModel extends JsonModel with JsoniterJsonParsing
