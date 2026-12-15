# Model

<p class="learning-goal">How do we handle the same value arriving in different formats?</p>

Different sources can represent the same value in different ways, but our application should not have to know how each source represents it.

A **model** is an instance of `ValueModel`. It describes the kinds of data a source can supply and provides decoders that understand them.

## Match the input

An environment variable gives us the string `"8080"`. A JSON file can give us the number `8080` directly. In both cases, the server needs an `Int`.

Decval supplies `flatModel` and `jsonModel` as ready-to-use values. The first decoder belongs to a model for flat text sources. The second belongs to a model for structured values.

```scala
import decval.*

val textPort: flatModel.Decoder[Int] =
  flatModel.int

val jsonPort: jsonModel.Decoder[Int] =
  jsonModel.int
```

Both produce `Int`. Their types tell you which source each can work with.

## Use the right decoder

This example uses the text model for a Scala map. The source and decoder belong to the same model.

```scala
val settings = Map("port" -> "8080")

val settingsSource = flatModel.source[Resolved](
  label = "Hardcoded"
)(
  lookup = keys => Right(settings)
)

val readPort = settingsSource(key = "port")
  .load(decoder = textPort)
```

Replacing `textPort` with `jsonPort` here would give a compile-time type error. Choose the model to match your input, even when the final Scala type stays the same.

[Compare built-in models and define your own →](../reference/models)
