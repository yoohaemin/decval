/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import EvalAccess.given
import munit.FunSuite

object ManagedModel extends JsonModel with Management

final class StoreManagerSuite extends FunSuite {

  import ManagedModel.*

  private case class Edit(actor: String, ticket: Long)

  private val change = Edit("operator", 42L)

  private val ref = source[Resolved]("arbitrary-application-provider")(_ => Right(Map.empty))

  private def declaration[A](
    decoder: Decoder[A],
    source: decval.Source[?],
    field: String,
    sensitive: Boolean = false
  ) =
    FieldDeclaration(
      field,
      Vector(
        SourceDeclaration(
          SourceKey(source, "path." + field),
          new Decoder(decoder.valueType, decoder.decode),
          sensitive,
          true
        )
      )
    )

  test("a manager accepts edits and returns the backend's audit records even for redacted values") {
    case class Audit(description: String)
    val rows  = InMemoryVersionedStore.make[Audit](EvalAccess)()
    val store = new VersionedStore[EvalAccess.Effect, Edit, Audit] {
      def current(paths: Vector[String])                     = rows.current(paths)
      def history(path: String)                              = rows.history(path)
      def setAll(updates: Vector[StoreUpdate], change: Edit) =
        rows.setAll(updates, Audit(s"Approved by ${change.actor} on #${change.ticket}"))
      def remove(path: String, expected: ExpectedRevision.Exact, change: Edit) =
        rows.remove(path, expected, Audit(s"Removed by ${change.actor} on #${change.ticket}"))
    }
    val source  = StoredSource("store", store)
    val manager = StoreManager(
      Vector(declaration(string, source, "token", sensitive = true)),
      source,
      Set.empty
    )
    val write =
      manager.set("token", StringValue("private"), ExpectedRevision.Absent, change)().toOption.get
    val created = Audit("Approved by operator on #42")
    assertEquals(write.change, created)
    assertEquals(store.current(Vector("path.token"))().toOption.get("path.token").change, created)
    val revoke  = Edit("reviewer", 43L)
    val removal =
      manager.remove("token", ExpectedRevision.Exact(write.revision), revoke)().toOption.get
    val removed = Audit("Removed by reviewer on #43")
    assertEquals(removal.change, removed)
    val history = manager.history("token", Set.empty)().toOption.get
    assertEquals(history.map(_.change), Vector(created, removed))
    assertEquals(history.map(_.value), Vector(Some(InspectedValue.Redacted), None))
  }

  test("stored aliases share restrictions while read permissions name one field") {
    val store  = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source = StoredSource("store", store)
    val fields = Vector(
      FieldDeclaration("private", source("key").sensitive.load(string).declarations),
      FieldDeclaration("alias", source("key").load(string).declarations),
      FieldDeclaration("hidden", source("other").unrecorded.load(string).declarations),
      FieldDeclaration("otherAlias", source("other").load(string).declarations)
    )
    val manager = StoreManager(fields, source, Set.empty)
    val input   = StringValue("sentinel")
    val entries = Vector("private", "hidden").map(field =>
      manager.set(field, input, ExpectedRevision.Absent, change)().toOption.get
    )
    val readable = Set("private", "otherAlias")
    import InspectedValue.*
    assertEquals(
      manager.overrides(readable)().toOption.get.map(_.currentValue),
      Vector(Value(Recorded(input)), Redacted, Unavailable, Unavailable)
    )
    assertEquals(
      manager.history("alias", readable)().toOption.get.map(_.value),
      Vector(Some(Redacted))
    )
    assertEquals(
      manager.history("otherAlias", readable)().toOption.get.map(_.value),
      Vector(Some(Unavailable))
    )
    assertEquals(
      manager.overrides(Set.empty)().toOption.get.map(_.currentRevision),
      Vector(0, 0, 1, 1).map(i => Some(entries(i).revision))
    )
  }

  test("validation, required nullable removal, and exact revision conflicts") {
    val store   = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source  = StoredSource("store", store)
    val manager = StoreManager(
      Vector(declaration(option(string), source, "nullable"), declaration(int, source, "count")),
      source,
      Set("nullable")
    )
    val entry = manager.set("nullable", NullValue, ExpectedRevision.Absent, change)().toOption.get
    assertEquals(
      manager.remove("nullable", ExpectedRevision.Exact(entry.revision), change)(),
      Left(ManagementError.RequiredField("nullable"))
    )
    assertEquals(store.history("path.nullable")().toOption.get.size, 1)
    assert(manager.set("count", StringValue("invalid"), ExpectedRevision.Absent, change)().isLeft)
    val count = manager.set("count", NumberValue(2), ExpectedRevision.Absent, change)().toOption.get
    assert(manager.remove("count", ExpectedRevision.Exact(-1), change)().isLeft)
    assert(
      manager
        .remove("count", ExpectedRevision.Exact(count.revision), change)()
        .toOption
        .get
        .value
        .isEmpty
    )
    assertEquals(
      manager.history("count", Set.empty)().toOption.get.map(_.value),
      Vector(Some(InspectedValue.Value(Recorded(NumberValue(2)))), None)
    )
  }

  test("required names must resolve to writable declarations of this model") {
    val store  = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source = StoredSource("store", store)
    object other extends JsonModel
    val foreign = FieldDeclaration(
      "foreign",
      Vector(
        SourceDeclaration(SourceKey(source, "foreign"), other.int, false, true)
      )
    )
    val declarations =
      Vector(declaration(int, source, "count"), declaration(int, ref, "readonly"), foreign)
    Vector("missing", "readonly", "foreign").foreach { name =>
      intercept[IllegalArgumentException](StoreManager(declarations, source, Set("count", name)))
    }
    assertEquals(store.current(Vector("path.count", "foreign"))(), Right(Map.empty))
  }

  test("duplicate field names are rejected regardless of writability, order or required policy") {
    val store    = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source   = StoredSource("store", store)
    val writable = declaration(int, source, "count")
    val readonly = declaration(int, ref, "count")
    for {
      declarations <- Vector(
        Vector(writable, readonly),
        Vector(readonly, writable),
        Vector(writable, writable)
      )
      required <- Vector(Set.empty[String], Set("count"))
    } {
      val error = intercept[IllegalArgumentException](StoreManager(declarations, source, required))
      assert(error.getMessage.contains("field names must be unique"))
    }
    assertEquals(store.history("path.count")(), Right(Vector.empty))
  }

  test("a required field's key cannot be removed through another field that reads it") {
    val store   = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source  = StoredSource("store", store)
    val alias   = FieldDeclaration("alias", declaration(option(int), source, "count").sources)
    val manager = StoreManager(
      Vector(declaration(int, source, "count"), alias, declaration(int, source, "other")),
      source,
      Set("count")
    )
    val entry = manager.set("count", NumberValue(1), ExpectedRevision.Absent, change)().toOption.get
    Vector("count", "alias").foreach { field =>
      assertEquals(
        manager.remove(field, ExpectedRevision.Exact(entry.revision), change)(),
        Left(ManagementError.RequiredField(field))
      )
    }
    assertEquals(store.current(Vector("path.count"))().map(_.keySet), Right(Set("path.count")))
    val other = manager.set("other", NumberValue(2), ExpectedRevision.Absent, change)().toOption.get
    assert(manager.remove("other", ExpectedRevision.Exact(other.revision), change)().isRight)
  }

  test("a write through one field must pass every decoder that loads the same key") {
    val store   = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source  = StoredSource("store", store)
    val count   = FieldDeclaration("count", source("count").load(int).declarations)
    val alias   = FieldDeclaration("alias", source("count").load(option(int)).declarations)
    val manager = StoreManager(Vector(count, alias), source, Set.empty)
    assertEquals(
      manager.set("alias", NullValue, ExpectedRevision.Absent, change)(),
      Left(ManagementError.InvalidValue("alias", DecodeError.Expected("number", "null")))
    )
    assertEquals(store.history("count")().map(_.size), Right(0))
    assert(manager.set("alias", NumberValue(3), ExpectedRevision.Absent, change)().isRight)
  }

  test("a key a required field falls back to cannot be removed through another field") {
    val store    = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source   = StoredSource("store", store)
    val fallback = source("fallback").load(int)
    val port = FieldDeclaration("port", source("primary").load(int).orElse(fallback).declarations)
    val manager =
      StoreManager(
        Vector(port, FieldDeclaration("alias", fallback.declarations)),
        source,
        Set("port")
      )
    val entry = manager.set("alias", NumberValue(1), ExpectedRevision.Absent, change)().toOption.get
    assertEquals(
      manager.remove("alias", ExpectedRevision.Exact(entry.revision), change)(),
      Left(ManagementError.RequiredField("alias"))
    )
    assertEquals(store.history("fallback")().map(_.size), Right(1))
  }

  test("projections apply the strictest options of a field's declarations of the stored key") {
    val store  = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source = StoredSource("store", store)
    // Each field reads its key plainly first, then again with a stricter option.
    val fields = Vector(
      FieldDeclaration(
        "secret",
        source("secret").load(string).orElse(source("secret").sensitive.load(string)).declarations
      ),
      FieldDeclaration(
        "hidden",
        source("hidden").load(string).orElse(source("hidden").unrecorded.load(string)).declarations
      )
    )
    val manager = StoreManager(fields, source, Set.empty)
    val stored  = Recorded(StringValue("sentinel-secret"))
    fields.foreach(field =>
      manager.set(field.field, StringValue("sentinel-secret"), ExpectedRevision.Absent, change)()
    )
    val loaded = Loaded(
      (),
      fields.map(field =>
        ResolvedField(field, Resolution(field.sources.head.source, Some(stored), Map.empty, None))
      )
    )
    def projections(readable: Set[String]): Vector[Vector[InspectedValue]] = Vector(
      Inspection.safe(loaded, readable).map(_.value),
      manager.overrides(readable)().toOption.get.map(_.currentValue),
      fields.flatMap(field =>
        manager.history(field.field, readable)().toOption.get.flatMap(_.value)
      )
    )
    import InspectedValue.*
    assertEquals(projections(Set.empty), Vector.fill(3)(Vector(Redacted, Unavailable)))
    assertEquals(
      projections(Set("secret", "hidden")),
      Vector.fill(3)(Vector(Value(stored), Unavailable))
    )
  }

  test("writes are validated by the decoder the stored source loads with") {
    trait Managed[F[+_]] { def port: F[Int]; def host: F[Option[String]] }
    val store                     = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source                    = StoredSource("store", store)
    val intText: TextDecoder[Int] = _.toIntOption.toRight(DecodeError.Invalid("int"))
    val declarations              = LoadPlan
      .of[Managed](new Managed[Load[EvalAccess.Effect, FieldLoadError]] {
        def port: Loader[EvalAccess.Effect, FieldLoadError, Int, Boolean] =
          source("path.port").load(string.emap(intText))
        def host: Loader[EvalAccess.Effect, FieldLoadError, Option[String], Boolean] =
          source("path.host").load(string).optionalIfMissing
      })
      .declarations
    val manager = StoreManager(declarations, source, Set.empty)
    assert(manager.set("port", StringValue("8080"), ExpectedRevision.Absent, change)().isRight)
    assert(manager.set("port", NumberValue(1), ExpectedRevision.Exact(1), change)().isLeft)
    assert(manager.set("host", NullValue, ExpectedRevision.Absent, change)().isLeft)
  }

  test("flat-model writes and loading apply the same source coercion") {
    object flat extends FlatModel with Management
    val store   = flat.InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source  = flat.StoredSource("flat", store)
    val loader  = source("port").load(flat.int)
    val manager =
      flat.StoreManager(Vector(FieldDeclaration("port", loader.declarations)), source, Set.empty)
    assert(manager.set("port", flat.StringValue("7"), ExpectedRevision.Absent, change)().isRight)
    assert(manager.set("port", flat.StringValue("bad"), ExpectedRevision.Exact(1), change)().isLeft)
    loader.run((source, key) => source.lookup(key))() match {
      case LoadResult.Found(value, resolution) =>
        assertEquals(value, 7)
        assertEquals(resolution.value.flatMap(flat.recorded), Some(flat.NumberValue(7)))
      case other => fail(s"unexpected $other")
    }
  }

  test("unknown fields and declarations of other sources grant no writes irrespective of labels") {
    val store   = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source  = StoredSource("store", store)
    val manager = StoreManager(Vector(declaration(int, ref, "readonly")), source, Set.empty)
    assertEquals(
      manager.set("missing", NumberValue(1), ExpectedRevision.Absent, change)(),
      Left(ManagementError.UnknownField("missing"))
    )
    assertEquals(
      manager.set("readonly", NumberValue(1), ExpectedRevision.Absent, change)(),
      Left(ManagementError.NotWritable("readonly"))
    )
    assertEquals(store.history("path.readonly")(), Right(Vector.empty))
  }

  test("a declaration of another model on the same store is not writable through this manager") {
    object other extends JsonModel
    val store   = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source  = StoredSource("store", store)
    val foreign = FieldDeclaration(
      "port",
      Vector(
        SourceDeclaration(
          SourceKey(source, "path.port"),
          new other.Decoder(other.NumberType, other.int.decode),
          false,
          true
        )
      )
    )
    val manager = StoreManager(Vector(foreign), source, Set.empty)
    assertEquals(
      manager.set("port", NumberValue(1), ExpectedRevision.Absent, change)(),
      Left(ManagementError.NotWritable("port"))
    )
    assertEquals(
      manager.overrides(Set.empty)().toOption.get.map(_.currentValue),
      Vector(InspectedValue.Unavailable)
    )
  }

  test("exact per-call allowlists reveal one sensitive field across all projections") {
    val store        = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source       = StoredSource("store", store)
    val blocking     = declaration(boolean, source, "blocking", sensitive = true)
    val secret       = declaration(string, source, "secret", sensitive = true)
    val declarations = Vector(blocking, secret)
    val manager      = StoreManager(declarations, source, Set.empty)
    assertEquals(
      manager.overrides(Set.empty)().toOption.get.map(_.currentValue),
      Vector.fill(2)(InspectedValue.Redacted)
    )
    manager.set("blocking", BooleanValue(true), ExpectedRevision.Absent, change)()
    val write =
      manager.set("secret", StringValue("sentinel-secret"), ExpectedRevision.Absent, change)()
    assertEquals(write.toString, "Right(StoreEntry(revision=2))")
    val loaded = Loaded(
      (),
      Vector(
        ResolvedField(
          blocking,
          Resolution(
            SourceKey(source, "path.blocking"),
            Some(Recorded(BooleanValue(true))),
            Map.empty,
            None
          )
        ),
        ResolvedField(
          secret,
          Resolution(
            SourceKey(source, "path.secret"),
            Some(Recorded(StringValue("sentinel-secret"))),
            Map.empty,
            None
          )
        )
      )
    )
    val allow = Set("blocking", "path.secret", "unknown")
    assertEquals(Inspection.safe(loaded).map(_.value), Vector.fill(2)(InspectedValue.Redacted))
    assertEquals(
      Inspection.safe(loaded, allow).map(_.value),
      Vector(InspectedValue.Value(Recorded(BooleanValue(true))), InspectedValue.Redacted)
    )
    assertEquals(
      manager.overrides(allow)().toOption.get.map(_.currentValue),
      Vector(InspectedValue.Value(Recorded(BooleanValue(true))), InspectedValue.Redacted)
    )
    assertEquals(
      manager.history("blocking", allow)().toOption.get.head.value,
      Some(InspectedValue.Value(Recorded(BooleanValue(true))))
    )
    assertEquals(
      manager.history("secret", allow)().toOption.get.head.value,
      Some(InspectedValue.Redacted)
    )
    assert(!manager.overrides(allow)().toString.contains("sentinel-secret"))
    assert(declarations.forall(_.sources.head.sensitive))
  }

  test("metadata-only recording cannot be overridden by an allowlist") {
    val store    = InMemoryVersionedStore.make[Edit](EvalAccess)()
    val source   = StoredSource("store", store)
    val declared = declaration(string, source, "private", sensitive = true)
    val hidden   = declared.copy(sources = declared.sources.map(_.copy(recordValue = false)))
    val manager  = StoreManager(Vector(hidden), source, Set.empty)
    manager.set("private", StringValue("secret"), ExpectedRevision.Absent, change)()
    assertEquals(
      manager.overrides(Set("private"))().toOption.get.head.currentValue,
      InspectedValue.Unavailable
    )
  }

  test(
    "no client-visible output renders application source state, decoders or throwable messages"
  ) {
    type F[A] = EvalAccess.Effect[A]
    trait Secret[G[+_]] { def pw: G[String] }
    val sentinel                                                          = "sentinel-secret"
    var outcome: () => Either[Throwable, Map[String, SourceValue[Value]]] =
      () => Right(Map("pw" -> SourceValue(StringValue("value"))))
    final case class Vault(password: String) extends Source[F]("vault") {
      def read(keys: Vector[String]): F[Either[Throwable, Map[String, SourceValue[Value]]]] =
        () => outcome()
    }
    val decoder = new (Value => Either[DecodeError, String]) {
      def apply(value: Value) = string.decode(value)
      override def toString   = sentinel
    }
    val plan = LoadPlan.of[Secret](new Secret[Load[F, FieldLoadError]] {
      def pw: Loader[F, FieldLoadError, String, Boolean] =
        Vault(sentinel)("pw").sensitive.load(Decoder.instance(StringType) { case value =>
          decoder(value)
        })
    })
    val view                                  = View.of(plan)
    val initial                               = plan.direct()().toOption.get
    val unavailable: StorageError.Unavailable =
      StorageError.Unavailable(LoadCause(new RuntimeException(sentinel)))
    val failing = StoredSource(
      "failing",
      new VersionedStore[F, Edit, Edit] {
        def current(paths: Vector[String])                     = () => Left(unavailable)
        def history(path: String)                              = () => Left(unavailable)
        def setAll(updates: Vector[StoreUpdate], change: Edit) = () => Left(unavailable)
        def remove(path: String, expected: ExpectedRevision.Exact, change: Edit) =
          () => Left(unavailable)
      }
    )
    val manager = StoreManager(
      Vector(
        FieldDeclaration(
          "pw",
          Vector(
            SourceDeclaration(
              SourceKey(failing, "pw"),
              new Decoder(StringType, decoder),
              true,
              true
            )
          )
        )
      ),
      failing,
      Set.empty
    )
    val loaded = Vector(
      plan.dependencies,
      initial,
      Inspection.safe(initial),
      manager.overrides(Set.empty)(),
      manager.history("pw", Set.empty)()
    )
    outcome = () => Left(new RuntimeException(sentinel))
    val failed = Vector(
      plan.direct()(),
      intercept[RejectedLoad](view.load()).getMessage,
      manager.set("pw", StringValue("v"), ExpectedRevision.Absent, change)()
    )
    (loaded ++ failed).foreach(output => assert(!output.toString.contains(sentinel), output))
  }

}
