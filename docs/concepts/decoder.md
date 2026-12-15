# Decoder

<p class="learning-goal">How do we turn raw input into a value our application can use?</p>

A map can display distances in kilometers or miles. If it accepts any string, every place that draws a distance has to decide what to do with an unknown unit.

A **decoder** is an instance of a model’s `Decoder[A]` class. It turns raw input into an `A` or reports why it couldn’t.

## Name the choices

We can express the two choices as a Scala enum. The map can now ask for a `DistanceUnit`.

```scala
enum DistanceUnit {
  case Kilometers, Miles
}
```

## Decide what the text means

We write a function that recognizes the labels our supplier uses. It returns a Scala `Either`. A `Right` holds the unit. A `Left` holds a Decval decoding error.

```scala
import decval.*

def parseUnit(text: String): Either[DecodeError, DistanceUnit] =
  text match {
    case "km" => Right(DistanceUnit.Kilometers)
    case "mi" => Right(DistanceUnit.Miles)
    case _ => Left(DecodeError.Invalid(
      message = "Expected km or mi"
    ))
  }
```

## Teach Decval the rule

`flatModel.string` is Decval’s built-in text decoder. Its `emap` method takes our function and returns a new decoder with a different result type.

```scala
val distanceUnit: flatModel.Decoder[DistanceUnit] =
  flatModel.string.emap(refine = parseUnit)
```

When a loader uses this decoder, `"mi"` becomes `DistanceUnit.Miles`. An unknown label such as `"yards"` fails the load before the map draws anything.

[See how a loader pairs a decoder with a source →](./loader)
