/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import EvalAccess.given
import munit.FunSuite

object StoreModel extends JsonModel with Storage

final class StorageSuite extends FunSuite {

  import StoreModel.*

  private case class Edit(actor: String, ticket: Long)

  private val change = Edit("operator", 42L)

  private def store() = InMemoryVersionedStore.make[EvalAccess.Effect, Edit](EvalAccess)()

  test("storage summaries omit raw values and change details") {
    val db     = store()
    val value  = StringValue("sentinel-secret")
    val update = StoreUpdate("key", value, ExpectedRevision.Absent)
    val saved  = db.setAll(Vector(update), change)()
    assertEquals(update.toString, "StoreUpdate(<hidden>)")
    assertEquals(saved.toString, "Right(Vector(StoreEntry(revision=1)))")
    assertEquals(db.history("key")().toString, "Right(Vector(HistoryEntry(revision=1)))")
    assertEquals(saved.toOption.get.head.value, value)
  }

  test("set, history, explicit null and removal remain distinct") {
    val db    = store()
    val first = db.set("key", NullValue, ExpectedRevision.Absent, change)().toOption.get
    assertEquals(db.current(Vector("key"))().toOption.get("key").value, NullValue)
    val removed: Either[StorageError.Conflict, HistoryEntry[Nothing, Edit]] =
      db.remove("key", ExpectedRevision.Exact(first.revision), change)()
    assert(removed.isRight)
    assertEquals(db.current(Vector("key"))(), Right(Map.empty))
    assertEquals(db.history("key")().toOption.get.map(_.value), Vector(Some(NullValue), None))
  }

  test("a custom store cannot return a value-bearing removal receipt") {
    val errors = compileErrors("""
      new VersionedStore[Resolved, Unit] {
        def current(paths: Vector[String]) = Right(Map.empty)
        def history(path: String) = Right(Vector.empty)
        def setAll(updates: Vector[StoreUpdate], change: Unit) = Right(Vector.empty)
        def remove(path: String, expected: ExpectedRevision.Exact, change: Unit) =
          Right(HistoryEntry(path, Some(NullValue), 1L, java.time.Instant.EPOCH, change))
      }
    """)
    assert(errors.contains("NullValue") && errors.contains("Required: Nothing"), errors)
  }

  test("batch writes preserve input order and conflicts preserve the entire state") {
    val db      = store()
    val entries = db
      .setAll(
        Vector(
          StoreUpdate("z", NumberValue(1), ExpectedRevision.Absent),
          StoreUpdate("a", NumberValue(2), ExpectedRevision.Absent)
        ),
        change
      )()
      .toOption
      .get
    assertEquals(entries.map(_.path), Vector("z", "a"))
    val before = db.current(Vector("a", "z"))()
    assertEquals(entries.map(_.change), Vector(change, change))
    assertEquals(
      before.toOption.get.view.mapValues(_.change).toMap,
      Map("a" -> change, "z" -> change)
    )
    val histories = entries.map(e => db.history(e.path)())
    val conflict  = db.setAll(
      Vector(
        StoreUpdate("new", NullValue, ExpectedRevision.Absent),
        StoreUpdate("a", NumberValue(3), ExpectedRevision.Exact(-1))
      ),
      change
    )()
    assertEquals(
      conflict,
      Left(StorageError.Conflict("a", ExpectedRevision.Exact(-1), Some(entries(1).revision)))
    )
    assertEquals(db.current(Vector("a", "z", "new"))(), before)
    assertEquals(entries.map(e => db.history(e.path)()), histories)
    assertEquals(db.history("new")(), Right(Vector.empty))
  }

  test("empty and duplicate batches consume no revisions") {
    val db = store()
    assertEquals(db.setAll(Vector.empty, change)(), Right(Vector.empty))
    val update = StoreUpdate("same", NullValue, ExpectedRevision.Absent)
    assertEquals(
      db.setAll(Vector(update, update), change)(),
      Left(StorageError.DuplicatePath("same"))
    )
    assertEquals(db.history("same")(), Right(Vector.empty))
    assertEquals(
      db.set("same", NullValue, ExpectedRevision.Absent, change)().toOption.get.revision,
      1L
    )
  }

  test("the current entry of a path is its latest write, after overwrites and removals") {
    val db = store()
    db.set("key", NumberValue(1), ExpectedRevision.Absent, change)()
    db.set("key", NumberValue(2), ExpectedRevision.Exact(1), change)()
    db.set("other", NumberValue(9), ExpectedRevision.Absent, change)()
    db.remove("key", ExpectedRevision.Exact(2), change)()
    assertEquals(
      db.set("key", NumberValue(1), ExpectedRevision.Exact(2), change)(),
      Left(StorageError.Conflict("key", ExpectedRevision.Exact(2), None))
    )
    val readded = db.set("key", NumberValue(3), ExpectedRevision.Absent, change)().toOption.get
    assertEquals(readded.revision, 5L)
    assertEquals(
      db.current(Vector("key", "other"))().map(_.view.mapValues(_.revision).toMap),
      Right(Map("key" -> 5L, "other" -> 3L))
    )
    assertEquals(db.current(Vector("key"))().map(_("key")), Right(readded))
  }

  test("stored source bridge uses supplied label, revisions, and effect") {
    val db     = store()
    val entry  = db.set("key", BooleanValue(true), ExpectedRevision.Absent, change)().toOption.get
    val source = StoredSource("application-owned", db)
    val value  = source.read(Vector("key"))().toOption.get("key")
    assertEquals(source.label, "application-owned")
    assertEquals(value.version, Some(entry.revision.toString))
    assertEquals(value.value, BooleanValue(true))
  }

  test("a stored source feeds a loader and records the stored value in the store's model") {
    val db = store()
    db.set("port", NumberValue(8080), ExpectedRevision.Absent, change)()
    val source = StoredSource("db", db)
    source("port").load(int).run(((source, key) => source.lookup(key)))() match {
      case LoadResult.Found(8080, resolution) =>
        assertEquals(resolution.version, Some("1"))
        assertEquals(resolution.value.flatMap(recorded), Some(NumberValue(8080)))
      case other => fail(s"unexpected $other")
    }
  }

}
