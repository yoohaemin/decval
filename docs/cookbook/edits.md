# Validate a proposed change

<p class="learning-goal">We introduce a store manager that checks an edit with the field’s decoder before writing it.</p>

A sign accepts a number of rows. Someone submits the text `"many"`. The settings screen should reject the edit before the next reader sees it.

## Open an editable source

Use [decval-management and decval-zio](../reference/modules). The `Management` trait adds storage and editing to a model. Our `signs` object supplies JSON values and those operations.

```scala
import decval.*
import zio.*
import ZIOAccess.given

object signs extends JsonModel with Management

trait Layout[F[+_]] {
  def rows: F[Int]
}

case class Edit(actor: String, reason: String)

val open = signs.InMemoryVersionedStore.make[Edit](F = ZIOAccess)
```

## Give the manager the same declarations

`StoredSource` makes a store readable. `StoreManager` uses the plan’s declarations to find the decoder for each writable field. Here `rows` must pass `signs.int`.

```scala
def editor(store: signs.VersionedStore[UIO, Edit, Edit]) = {
  val source = signs.StoredSource(
    label = "Signs",
    store = store
  )

  val layout = new Layout[ZIOAccess.Loader] {
    def rows = source(key = "rows").load(decoder = signs.int)
  }

  val plan = LoadPlan.of[Layout](blueprint = layout)
  signs.StoreManager(
    declarations = plan.declarations,
    source = source,
    requiredFields = Set.empty
  )
}
```

## Submit a bad value

`ExpectedRevision.Absent` requires that this be the first edit. Our `Edit` type records who requested it and why.

```scala
val change = Edit(
  actor = "Alex",
  reason = "Resize the board"
)

val program = for {
  store <- open
  manager = editor(store = store)
  edit <- manager.set(
    field = "rows",
    value = signs.StringValue(value = "many"),
    expected = ExpectedRevision.Absent,
    change = change
  )
  history <- store.history(path = "rows")
} yield (edit, history)
```

The edit returns `Left(ManagementError.InvalidValue(...))` and history is empty. Try `signs.NumberValue(value = 4)` to make the first successful edit.

The manager checks decoders for the location. [Rules comparing fields](./related) still run when the plan loads. See [revision checks](./overrides) for concurrent edits.
