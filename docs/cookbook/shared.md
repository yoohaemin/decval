# Share a decoder across models

<p class="learning-goal">We introduce a reusable decoding rule that states which building blocks it needs.</p>

A map reads a zoom level from a file or a device. Both must agree on the allowed range.

## Require numbers

Use [decval-core](../reference/modules). We write a trait. Its Scala self-type `this: Numbers =>` requires every model using the trait to supply Decval’s `Numbers` block.

```scala
import decval.*

trait ZoomLevels extends ValueModel {
  this: Numbers =>

  lazy val zoom: Decoder[Int] = int.emap(
    refine = n =>
      if (n >= 0 && n <= 22) Right(n)
      else Left(DecodeError.Invalid(
        message = "Zoom must be between 0 and 22"
      ))
  )
}
```

The `int` decoder comes from `Numbers`. `emap` adds our rule after integer conversion. A `lazy val` waits until the model is initialized before accessing that decoder.

## Reuse the rule

```scala
object file extends JsonModel with ZoomLevels
object sensor extends DoubleNumbers with ZoomLevels

val low = file.zoom.decode(file.NumberValue(value = 4))
val high = sensor.zoom.decode(sensor.NumberValue(value = 30))
```

`low` is `Right(4)`. `high` holds our range error. Use each model’s own `zoom` decoder with its sources. The models share the rule while keeping separate raw types.
