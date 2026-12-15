# Source

<p class="learning-goal">Where do we get the values for the keys we request?</p>

Think of a source as a read-only map that can fetch entries on demand. A map and a remote service can answer the same question. A remote request can also fail.

## Describe a lookup

This function stands in for a settings service. Decval can request several keys at once. The function returns just the entries it finds.

```scala
import decval.*

val data = Map("port" -> "8080", "host" -> "localhost")

def lookup(
  keys: Vector[String]
): Either[Throwable, Map[String, String]] = {
  val selected = data.filter { entry =>
    keys.contains(entry._1)
  }
  Right(selected)
}

val found = lookup(keys = Vector("port", "timeout"))
```

`found` contains only `port`. A successful read can return fewer entries than requested. A failed read would return `Left(error)`.

## Connect the lookup to Decval

The factory method `flatModel.source` adds a label for reports. `Resolved` selects plain Scala reads.

```scala
val settingsSource = flatModel.source[Resolved](
  label = "Hardcoded"
)(
  lookup = lookup
)

val port = settingsSource(key = "port")
```

`port` is now a location. Defining it has not called the lookup function.

A successful read with no matching key can trigger [fallback](../tutorial/port#use-a-default-only-when-missing). A failed read cannot.
