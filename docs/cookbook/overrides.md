# Manage overrides

<p class="learning-goal">We introduce revision checks, a way to detect when a value has changed since you last read it.</p>

An **override** is a stored value chosen in place of a default. A **revision** is the number that identifies a particular edit. Two people open a settings screen. Both see that maintenance mode has no override. One turns it on. The other tries to turn it off using the old screen.

Decval lets the second write say “save this only if the override is still absent.” The store checks that condition as part of the write.

## Start with an empty store

Use [decval-storage and decval-zio](../reference/modules). Decval supplies two traits. `JsonModel` provides JSON values such as booleans, and `Storage` adds the store types.

The following example combines them in an object called `settings`. Its `InMemoryVersionedStore.make` method builds a ZIO effect for opening an empty store.

```scala
import decval.*
import zio.*
import ZIOAccess.given

object settings extends JsonModel with Storage

case class Edit(actor: String, reason: String)

val openStore = settings.InMemoryVersionedStore.make[Edit](
  F = ZIOAccess
)
```

We’ll run `openStore` just once so both operators edit the same store.

## Describe the first edit

Our `Edit` case class records who requested the change and why. `ExpectedRevision` is an enum. Its `Absent` case expresses the condition “there was no override when I looked.”

In the first edit, Alex turns on maintenance mode. Our `enable` method calls `set` on the store, an instance of the `VersionedStore` trait. The store checks for an existing override and writes the value in one operation.

```scala
val key = "maintenance"
val firstEditor = Edit(
  actor = "Alex",
  reason = "Begin maintenance"
)

def enable(store: settings.VersionedStore[UIO, Edit, Edit]) = {
  store.set(
    path = key,
    value = settings.BooleanValue(value = true),
    expected = ExpectedRevision.Absent,
    change = firstEditor
  )
}
```

## Try a stale edit

Sam tries to turn maintenance mode off. Sam’s screen still shows no override, so the `disable` method sends the same `Absent` condition as Alex’s edit.

```scala
val secondEditor = Edit(
  actor = "Sam",
  reason = "End maintenance"
)

def disable(store: settings.VersionedStore[UIO, Edit, Edit]) = {
  store.set(
    path = key,
    value = settings.BooleanValue(value = false),
    expected = ExpectedRevision.Absent,
    change = secondEditor
  )
}
```

The following ZIO effect opens one store and runs Alex’s edit followed by Sam’s. It keeps both results so we can see which edit succeeded.

```scala
val edits = for {
  store <- openStore
  first <- enable(store = store)
  second <- disable(store = store)
} yield (first, second)
```

The first result is a `Right` containing a `StoreEntry` record with a revision number. The second is a `Left` containing `StorageError.Conflict`, an enum case. Maintenance mode stays on.

Show Sam the current value. If Sam still wants to change it, send `ExpectedRevision.Exact(value = revision)` with the revision Sam just reviewed.

This example checks revisions directly at the store. To also enforce a field’s decoder on edits, use an instance of the [StoreManager class](./edits).
