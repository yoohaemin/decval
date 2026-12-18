# Storage and management

Suppose an operator turns on maintenance mode from an admin page. Where does that change go?

The page writes an **override** to a separate store. The application reads from the same store. The original configuration file stays unchanged.

```text
Admin page                    Application
    │                              │
    │ set "maintenance"            │ load the plan
    ▼                              ▼
StoreManager                  StoredSource
    │                              │
    │ write                        │ read
    └────────► VersionedStore ◄────┘
```

The **manager** looks up the field named `maintenance` in the plan’s declarations. It checks the new value with the field’s decoder and writes it under the storage key, say `features.maintenance`.

If the plan tries the **stored source** first, the next load reads the override. When the key is absent, `orElse` can fall back to the file. Removing the override restores that fallback on the next load.

## VersionedStore

`Storage` is a trait you mix into a model, for example `object db extends JsonModel with Storage`. This gives you the trait `db.VersionedStore[F, C]`. Its methods perform reads and writes in the effect `F`. Your application chooses the type `C` for information that accompanies a change.

For example, an approval system might define `case class Approval(ticket: Long, reviewer: String)`. A store of type `db.VersionedStore[UIO, Approval]` requires an `Approval` on every write and removal. The backend decides how to interpret and persist it. All entries in a single `setAll` share the same approval. If the backend needs no extra information, choose `Unit` and pass `change = ()`.

A **revision** is a `Long` identifying a particular change. A `StoreEntry` is a case class for a stored value and its revision. A `HistoryEntry` records a change, including a removal. Both records expose the original `change` as a value of type `C`.

Printing a `StoreEntry`, `StoreUpdate` or `HistoryEntry` hides its contents. The raw values are still available through their fields. Use the manager’s inspection methods for display and avoid logging raw fields or serializing entire records to logs.

| Operation | Contract |
| --- | --- |
| `current` | Latest value for a path, absent after removal |
| `history` | Previous changes including removals |
| `set` | Write a single update |
| `setAll` | Write a batch atomically, reject duplicate paths and return results in input order |
| `remove` | Check the revision and record a value-free removal |

`ExpectedRevision` is an enum describing what a writer expects to find. The `Absent` case requires an empty location. `Exact(value = n)` requires revision `n`. If the expectation fails, the store returns `Conflict`, a case of the `StorageError` enum. Read again before deciding what to do.

`InMemoryVersionedStore` is Decval’s implementation for tests and demos. Its `make` factory method creates an empty store. Durable storage requires an application implementation that enforces revision checks and writes in the same transaction.

## StoredSource and StoreManager

`StoredSource` is a class that exposes a store as a readable source. It uses each entry’s revision as its version. An **override** is an entry you give priority over a default by reading this source first.

`Management` is a trait extending `Storage`. It adds the `StoreManager` class. A manager takes field declarations, a stored source and the set of fields that must remain present. Its `set` and `remove` methods edit entries. The `history` and `overrides` methods return information for display.

- **Writable fields** read from that stored source. The manager targets the first matching declaration of its model. A known field with no such declaration yields `NotWritable`, a case of the `ManagementError` enum.
- **Writes** must pass every matching decoder for the key, including aliases and fallback locations. Cross-field plan checks run when the plan loads.
- **Required fields** are listed explicitly. Removal protection applies to every key they read, including keys shared with another field.
- **History and overrides** follow [inspection rules](./sources#inspection). The manager redacts stored values according to those rules. History returns the original change metadata unchanged, so the application must decide which parts to display.

[Walk through two competing edits →](../cookbook/overrides)
