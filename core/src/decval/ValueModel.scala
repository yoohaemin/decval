/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * A value model: one representation of configuration data. Blocks (`Strings`, `Numbers`, …) each
 * add a case to `Value` and `ValueType` through lower bounds, extending `ValueCase` and `TypeCase`;
 * presets (`JsonModel`, `FlatModel`) are named mixes. One instance per representation:
 * `object file extends decval.JsonModel`. Everything that mentions `Value` lives here; the loading
 * algebra (`Loader`, `LoadPlan`, views, inspection) is model-independent.
 */
trait ValueModel {

  /**
   * Every value case extends this with its own type, so each value knows its type, and says how it
   * reads to an operator: `render` is what reports, inspection and management show. Caution: it is
   * only ever called on values already cleared for display; redaction happens before it.
   */
  abstract class ValueCase(final val valueType: ValueType) {

    /**
     * How this value reads in a report: `"text"`, `9090`, `true`, `[1, 2]`, `{a: 1}`, `null`.
     */
    def render: String

  }

  /**
   * Every type case extends this with its name and how it reads text; the name-only constructor is
   * for a type with no text form. The model's `fromText` is the one public way to read text.
   */
  abstract class TypeCase(
    name: String,
    private[decval] final val fromText: String => Either[DecodeError, Value]
  ) {

    /**
     * A type case with no text form: reading it from text is a decode error.
     */
    def this(name: String) =
      this(name, _ => Left(DecodeError.Invalid(s"no block reads $name from text")))

    // Only product decoding can supply an omitted member. Missing source keys still allow fallback.
    private[decval] def omittedMember: Option[Value] = None

    final override def toString: String = name

  }

  /**
   * Every value of this model: the union of the cases its blocks contribute.
   */
  type Value <: ValueCase

  /**
   * Every type a declaration can name in this model: the union of the type cases its blocks
   * contribute.
   */
  type ValueType <: TypeCase

  /**
   * Text is parsed by the declared type.
   */
  def fromText(text: String, expected: ValueType): Either[DecodeError, Value] =
    expected.fromText(text)

  /**
   * Runs on every source value before the decoder sees it. Identity unless a block sets a policy
   * (`TextSources`).
   */
  protected def coerce(raw: Value, expected: ValueType): Either[DecodeError, Value] = Right(raw)

  /**
   * How a value of this model becomes an `A`: the type a declaration names, and the decoding of a
   * value already coerced to that type. Built with `Decoder.instance`, `emap`, or a block's
   * constructors; `emap` and derivation inherit the declared type from the decoders they build on,
   * `instance` takes it beside the decoding, so pairing them is its caller's care. There is no
   * encoder: the library only reads.
   */
  final class Decoder[+A] private[decval] (
    /**
     * The type a declaration using this decoder names; the model uses it for coercion.
     */
    val valueType: ValueType,
    /**
     * Decodes a value already coerced to `valueType`. Must not throw.
     */
    val decode: Value => Either[DecodeError, A]
  ) {

    private[decval] def checked(raw: Value): Either[DecodeError, (Value, A)] =
      coerce(raw, valueType).flatMap(value => decode(value).map(value -> _))

    // Application decoding functions may render secrets; never include them in diagnostics.
    override def toString: String = s"Decoder($valueType)"

    /**
     * Validation and refinement on top of an existing decoder; the declared type is unchanged.
     */
    def emap[B](refine: A => Either[DecodeError, B]): Decoder[B] =
      new Decoder(valueType, decode(_).flatMap(refine))

  }

  /**
   * `instance`: a decoder from a type case and a partial decoding. The blocks build the rest:
   * `int`, `vector(string)`, `product[Settings](...)`.
   */
  object Decoder {

    // Stops at the first failure.
    private[decval] def decodeAll[I, A](inputs: Iterable[I])(
      decode: I => Either[DecodeError, A]
    ): Either[DecodeError, Vector[A]] =
      inputs.foldLeft[Either[DecodeError, Vector[A]]](Right(Vector.empty)) { (decoded, input) =>
        decoded.flatMap(values => decode(input).map(values :+ _))
      }

    /**
     * Values outside `decodeValue`'s domain fail with `DecodeError.Expected(expected, actual)`,
     * both rendered by the model.
     */
    def instance[A](expectedType: ValueType)(
      decodeValue: PartialFunction[Value, Either[DecodeError, A]]
    ): Decoder[A] =
      new Decoder(
        expectedType,
        decodeValue.applyOrElse(
          _,
          other => Left(DecodeError.Expected(expectedType.toString, other.valueType.toString))
        )
      )

  }

  /**
   * The text form of a value decoder: parses the text as the decoder's declared type with the
   * model's `fromText`, then decodes.
   */
  final def text[A](decoder: Decoder[A]): TextDecoder[A] =
    value => fromText(value, decoder.valueType).flatMap(decoder.decode)

  /**
   * A value of this model, as resolutions and inspection carry it. A type pattern on a class nested
   * in a model matches only that model's instances, so a model recovers only its own.
   */
  final case class Recorded(value: Value) {

    /**
     * The recorded value as it reads in a report.
     */
    def render: String = value.render

    override def toString: String = "Recorded(<hidden>)"

  }

  /**
   * `Some` iff the record was made by this model.
   */
  final def recorded(recorded: ValueModel#Recorded): Option[Value] =
    Some(recorded).collect { case mine: Recorded => mine.value }

  /**
   * `Some` iff the declaration was made by this model.
   */
  final def decoder(declaration: SourceDeclaration): Option[Decoder[Any]] =
    Some(declaration.decoder).collect { case mine: Decoder[?] => mine }

  /**
   * This model's sources. Shadows `decval.Source` on purpose: inside a model, `Source` always means
   * this model's. Applications implement batch acquisition; interpreters may specialize `lookup`
   * for batching.
   */
  abstract class Source[F[+_]](label: String) extends decval.Source[F](label) { self =>

    /**
     * This source hands over this model's values.
     */
    final type Value = ValueModel.this.Value

    /**
     * Keeps `keys` of this source in memory, refreshed in the background as `policy` decides once
     * an adapter runs the cache (`ZIOAccess.keepFresh`). Construction reads the keys once and
     * serves that read whatever it is: a failure makes reads of those keys fail until a refresh
     * succeeds. A failed refresh keeps the last good value. The cache's `source` serves the keys
     * from memory and reads other keys from this source.
     */
    def liveCache(
      keys: Vector[String],
      policy: RefreshPolicy[Map[String, SourceValue[Value]]]
    )(using A: RuntimeAccess[F]): F[LiveCache[F, Source[F]]] =
      validatedLiveCache(keys, policy)(_ => Vector.empty)

    /**
     * Check each successful batch before publication. A rejection counts as a failed refresh.
     */
    def validatedLiveCache(
      keys: Vector[String],
      policy: RefreshPolicy[Map[String, SourceValue[Value]]]
    )(
      check: Map[String, SourceValue[Value]] => Vector[Any]
    )(using A: RuntimeAccess[F]): F[LiveCache[F, Source[F]]] = {
      val known      = keys.distinct
      val cachedKeys = known.toSet
      val decide     = policy
      def readKnown  = A.map(A.attempt(A.map(self.read(known))(_.flatMap { batch =>
        val errors = check(batch)
        Either.cond(errors.isEmpty, batch, new RejectedLoad(errors))
      })))(_.flatten)
      A.flatMap(readKnown) { initial =>
        A.flatMap(A.now) { time =>
          val failures = if (initial.isRight) 0 else 1
          A.map(
            A.state(
              internal.LiveState(initial, Option.when(initial.isRight)(time), time, failures, false)
            )
          ) { cell =>
            new LiveCache[F, Source[F]] {
              type Batch = Map[String, SourceValue[Value]]
              // A source may return a full snapshot. Only merge the keys it was asked to serve,
              // so a passthrough read cannot replace a pinned value or fill a pinned miss.
              private def select(batch: Batch, keys: Vector[String]) =
                keys.iterator.flatMap(key => batch.get(key).map(key -> _))

              private def reader(stateRead: F[internal.LiveState[Value]]): Source[F] =
                new Source[F](self.label) {
                  override private[decval] def capture: Option[F[decval.Source[F]]] =
                    Some(A.map(stateRead)(s => reader(A.pure(s))))
                  def read(requested: Vector[String]) = {
                    val (served, other) = requested.partition(cachedKeys.contains)
                    val memory          =
                      if (served.isEmpty) A.pure(Right(Map.empty[String, SourceValue[Value]]))
                      else
                        A.map(stateRead)(_.served.map(batch => select(batch, served).toMap))
                    if (other.isEmpty) memory
                    else
                      A.flatMap(memory) {
                        case Right(found) =>
                          A.map(self.read(other))(_.map(batch => found ++ select(batch, other)))
                        case failure => A.pure(failure)
                      }
                  }
                }
              val source  = reader(cell.get)
              val policy  = decide
              val first   = SourceRefresh(initial, failures)
              def refresh = cell.modifyEffect { state =>
                A.flatMap(readKnown) { outcome =>
                  A.map(A.now) { time =>
                    val next = outcome match {
                      case Right(_) =>
                        state.copy(
                          served = outcome,
                          lastSuccess = Some(time),
                          lastAttempt = time,
                          failures = 0
                        )
                      case Left(_) =>
                        state.copy(
                          served = state.served.orElse(outcome),
                          lastAttempt = time,
                          failures = state.failures + 1
                        )
                    }
                    SourceRefresh(outcome, next.failures) -> next
                  }
                }
              }
              def status = A.map(cell.get)(state =>
                SourceStatus(
                  self.label,
                  state.lastSuccess,
                  state.lastAttempt,
                  state.failures,
                  state.stopped
                )
              )
              def stop = cell.modifyEffect(state => A.pure(() -> state.copy(stopped = true)))
            }
          }
        }
      }
    }

    /**
     * Select a key exactly as the source interprets it. Source labels and keys are public in error
     * summaries, including for sensitive locations.
     */
    def apply(key: String): Location = new Location(key, false, true)

    /**
     * A key of this source together with its options. The key is fixed; `sensitive` and
     * `unrecorded` return a new location, and `load` builds the loader. Writability is not an
     * option: a field is writable through a `StoreManager` when it reads from that manager's store.
     */
    final class Location private[Source] (
      /**
       * The key in this source.
       */
      val key: String,
      isSensitive: Boolean,
      isRecorded: Boolean
    ) {

      /**
       * Inspection redacts the value unless the field is allowlisted. Load summaries omit decoder
       * messages for every declaration of this key on this source in the plan.
       */
      def sensitive: Location = new Location(key, true, isRecorded)

      /**
       * The value is never recorded, so even an allowlisted inspection shows none.
       */
      def unrecorded: Location = new Location(key, isSensitive, false)

      /**
       * A loader for this location with the given decoder: coerces to the decoder's type, then
       * decodes. Missing key is `NotFound`; a read failure or a decode failure stops the fallback
       * chain.
       */
      def load[A](decoder: Decoder[A]): Loader[F, FieldLoadError, A, true] =
        new Loader[F, FieldLoadError, A, true] {
          val location     = SourceKey(self, key)
          val declarations = Vector(
            SourceDeclaration(
              location,
              new Decoder(decoder.valueType, decoder.decode),
              isSensitive,
              isRecorded
            )
          )
          val dependencies                                   = Vector(location)
          def run(read: SourceReader[F])(using F: Access[F]) = F.map(read(self, key)) {
            case Left(cause) =>
              LoadResult.Failed(FieldLoadError.Unavailable(location, LoadCause(cause)))
            case Right(None)              => LoadResult.NotFound(location)
            case Right(Some(sourceValue)) =>
              decoder.checked(sourceValue.value) match {
                case Left(error) => LoadResult.Failed(FieldLoadError.Decode(location, error))
                case Right((coerced, decoded)) =>
                  LoadResult.Found(
                    decoded,
                    Resolution(
                      location,
                      Option.when(isRecorded)(Recorded(coerced)),
                      sourceValue.metadata,
                      sourceValue.version
                    )
                  )
              }
          }
        }

      override def toString: String = s"Location($key)"

    }

  }

  /**
   * A source from a batch read: given the keys a plan needs, return the ones found. Caution:
   * `batch` must not throw; failures belong in the `Left`, where they become `Unavailable` with a
   * sanitized cause.
   */
  def source[F[+_]](label: String)(
    batch: Vector[String] => F[Either[Throwable, Map[String, SourceValue[Value]]]]
  ): Source[F] =
    new Source[F](label) { def read(keys: Vector[String]) = batch(keys) }

}
