/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import scala.collection.immutable.VectorMap
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import com.typesafe.config.{ Config, ConfigException, ConfigFactory, ConfigList, ConfigObject }

/**
 * HOCON through Typesafe Config, converted into a JSON-shaped model:
 * `object file extends JsonModel with TypesafeHoconParsing`.
 */
trait TypesafeHoconParsing extends ValueModel {
  this: Strings & Numbers & Booleans & Nulls & Arrays & Objects =>

  /**
   * HOCON through Typesafe Config: parse text to a snapshot, read keys from it, and serve it as a
   * source.
   */
  object TypesafeConfigSource {

    /**
     * Typesafe's parser and resolver: substitutions may read environment variables and includes may
     * read files, URLs or the classpath, so run it inside the application's effect.
     */
    def parse(text: String): Either[Throwable, Config] =
      attempt(ConfigFactory.parseString(text).resolve())

    /**
     * A source over an already-parsed snapshot, for any effect.
     */
    def source[F[+_]](label: String, snapshot: Config)(using F: Access[F]): Source[F] =
      TypesafeHoconParsing.this.source(label)(keys => F.pure(read(snapshot, keys)))

    /**
     * Reads the given paths from a parsed snapshot. A path that is not valid HOCON is absent, not a
     * failure; nulls are present as `NullValue`.
     */
    def read(
      snapshot: Config,
      paths: Vector[String]
    ): Either[Throwable, Map[String, SourceValue[Value]]] =
      attempt {
        paths.flatMap { path =>
          // A key that is not a valid HOCON path names nothing, so it is absent.
          val present =
            try snapshot.hasPathOrNull(path)
            catch { case _: ConfigException.BadPath => false }
          Option.when(present)(
            path -> SourceValue[Value](
              if (snapshot.getIsNull(path)) NullValue
              else fromTypesafeValue(snapshot.getValue(path))
            )
          )
        }.toMap
      }

    // Typesafe's parser recurses on nesting, so deep text overflows the stack: that is a failure
    // of the text, as are numbers beyond the model's range.
    private def attempt[A](body: => A): Either[Throwable, A] =
      try Right(body)
      catch { case error @ (NonFatal(_) | _: StackOverflowError) => Left(error) }

    private def fromTypesafeValue(value: com.typesafe.config.ConfigValue): Value =
      value match {
        case list: ConfigList  => ArrayValue(list.asScala.toVector.map(fromTypesafeValue))
        case obj: ConfigObject =>
          ObjectValue(
            obj.asScala.iterator.map((key, child) => key -> fromTypesafeValue(child)).to(VectorMap)
          )
        case scalar =>
          scalar.unwrapped match {
            case text: String => StringValue(text)
            // The source text (a number read as a string keeps it; rendering rounds through
            // double), so the model's number block decides precision and range.
            case _: java.lang.Number =>
              number(scalar.atKey("n").getString("n"))
                .getOrElse(throw new NumberFormatException("number is out of the model's range"))
            case flag: java.lang.Boolean => BooleanValue(flag.booleanValue)
            case _                       => NullValue
          }
      }

  }

}

/**
 * The JSON model fed by HOCON, ready to use: `typesafeHoconModel.TypesafeConfigSource.parse(text)`.
 */
object typesafeHoconModel extends JsonModel with TypesafeHoconParsing
