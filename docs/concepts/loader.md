# Loader

<p class="learning-goal">How do we tell Decval where to find one value and how to read it?</p>

A location tells you where to look. A decoder tells you what counts as a valid result. A **loader** is an instance of the `Loader` trait combining those choices.

::: details Example setup (Decval Core)
```scala
import decval.*

val settings = Map("port" -> "8080")

val settingsSource = flatModel.source[Resolved](
  label = "Hardcoded"
)(
  lookup = keys => Right(settings)
)
```
:::

## Select one location

The map in the setup contains `"port" -> "8080"`. This line selects the entry without reading it.

```scala
val port = settingsSource(key = "port")
```

## Choose two interpretations

The same location can produce different instructions. Each call to `load` returns a loader with the decoder’s result type.

```scala
val asNumber: DirectAccess.Loader[Int] =
  port.load(decoder = flatModel.int)

val asText: DirectAccess.Loader[String] =
  port.load(decoder = flatModel.string)
```

A field declared as `F[Int]` can use `asNumber`. Supplying `asText` for that field would fail to compile.

## Handle absence

The loader method `optionalIfMissing` changes the type of the result. It lets a caller distinguish a missing port from a port that is present.

```scala
val optionalPort: DirectAccess.Loader[Option[Int]] =
  asNumber.optionalIfMissing
```

An absent key now produces `None`. An invalid integer still rejects the load.

[Compare loader methods and errors →](../reference/errors)
