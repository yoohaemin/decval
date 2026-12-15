/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * Values an application already holds as Scala values, such as rows its store returned or keys a
 * client parsed, handed to a plan without a textual or tree form. Each kind is its own type case,
 * matched by identity, so a value reaches only the decoder of the kind it was made with. Reports
 * name the kind and never render the value.
 */
trait NativeValues extends ValueModel {

  /**
   * One kind of native value; two kinds with the same name are still different types.
   */
  final class NativeType[A](name: String) extends TypeCase(name)

  /**
   * A value of one kind.
   */
  final case class NativeValue[A](kind: NativeType[A], value: A) extends ValueCase(kind) {

    /**
     * The kind's name: values may be large or sensitive.
     */
    def render: String = s"<$kind>"

  }

  /**
   * This block's value case joins the model's `Value`.
   */
  type Value >: NativeValue[?] <: ValueCase

  /**
   * This block's type case joins the model's `ValueType`.
   */
  type ValueType >: NativeType[?] <: TypeCase

  /**
   * Decodes values of `kind` only.
   */
  def native[A](kind: NativeType[A]): Decoder[A] =
    Decoder.instance(kind) {
      case value: NativeValue[?] if value.kind eq kind => Right(value.value.asInstanceOf[A])
    }

  /**
   * One value with a source of its own, the usual shape of data read whole: `val rates =
   * cell[Rates]("rates")`, served by `rates.source(read)` or `rates.liveCache` and declared with
   * `rates.load(source)`. The label names the source, its single key and the kind.
   */
  final class Cell[A] private[NativeValues] (val label: String) {

    /**
     * The kind of this cell's value.
     */
    val kind: NativeType[A] = new NativeType[A](label)

    /**
     * A source whose only key is `label`, read by running `read`; a `Left` makes the field
     * `Unavailable`.
     */
    def source[F[+_]](read: F[Either[Throwable, A]])(using F: Access[F]): Source[F] =
      NativeValues.this.source[F](label)(keys =>
        if (keys.contains(label))
          F.map(read)(_.map(value => Map(label -> SourceValue[Value](NativeValue(kind, value)))))
        else F.pure(Right(Map.empty))
      )

    /**
     * `source(read)` kept in memory and refreshed as `policy` decides, which sees each value read;
     * the source's `liveCache` describes the cache.
     */
    def liveCache[F[+_]](read: F[Either[Throwable, A]])(policy: RefreshPolicy[A])(using
      RA: RuntimeAccess[F]
    ): F[LiveCache[F, Source[F]]] =
      validatedLiveCache(read)(policy)(_ => Vector.empty)

    /**
     * Reject invalid cell values before they can replace a previously accepted value.
     */
    def validatedLiveCache[F[+_]](read: F[Either[Throwable, A]])(policy: RefreshPolicy[A])(
      check: A => Vector[Any]
    )(using RA: RuntimeAccess[F]): F[LiveCache[F, Source[F]]] = {
      def unpack(batch: Map[String, SourceValue[Value]]): A =
        batch(label).value match {
          case value: NativeValue[?] if value.kind eq kind => value.value.asInstanceOf[A]
          case _ => throw new IllegalStateException("unexpected cell type")
        }
      source(read).validatedLiveCache(Vector(label), policy.contramap(unpack))(batch =>
        check(unpack(batch))
      )
    }

    /**
     * The loader of this cell's value from a source made by `source`.
     */
    def load[F[+_]](source: Source[F]): Loader[F, FieldLoadError, A, true] =
      source(label).load(native(kind))

  }

  /**
   * A cell named `label`.
   */
  def cell[A](label: String): Cell[A] = new Cell(label)

}

/**
 * Native values only, ready to use: `nativeModel.cell[Rates]("rates")`.
 */
object nativeModel extends NativeValues
