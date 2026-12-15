# Assemble a device model

<p class="learning-goal">We introduce building blocks, the traits that determine which raw values a model can hold.</p>

A sensor reports a binary frame, a switch and a temperature. A model can describe exactly those three kinds of input.

## Choose the blocks

Use [decval-core](../reference/modules). We name our Scala object `device`. Decval supplies the three traits.

```scala
import decval.*

object device extends Bytes
    with Booleans
    with DoubleNumbers
```

`Bytes` adds binary values. `Booleans` adds true and false. `DoubleNumbers` stores numbers as doubles. Each trait contributes both raw values and decoders.

## Read one frame

Our device driver supplies bytes directly. `BytesValue` is the case class the `Bytes` trait added to our model.

```scala
val frame = device.BytesValue(
  value = Vector[Byte](10, 20)
)

val decoded = device.bytes.decode(frame)
```

`decoded` is `Right(Vector(10, 20))`. The same model has `device.boolean` and `device.double`. It has no `device.string` because we left out `Strings`.

## Decide how much to build

Use an existing [model](../reference/models) if its representation fits. Compose traits when a source has a different set of raw values. If no trait describes one of them, [define a new kind of value](./coordinates).
