# Define a new raw value

<p class="learning-goal">We introduce a custom building block for data that arrives in a form Decval doesn’t already represent.</p>

A spatial database returns a point as a pair of coordinates. Several sources need the same raw type and a common rule for displaying it. For a single Scala object, [a cell](./native) is simpler.

## Define the application type

Use [decval-core](../reference/modules). This case class belongs to our application.

```scala
import decval.*

case class Point(x: Double, y: Double)
```

## Describe a point in the model

We write a trait called `Points`. Decval supplies `ValueModel` and its nested base classes. `PointType` names the kind of data. `PointValue` holds one reading. Its `render` method decides what a report can show.

```scala
trait Points extends ValueModel {
  case object PointType extends TypeCase("point")

  final case class PointValue(point: Point)
      extends ValueCase(PointType) {
    def render: String = "<point>"
  }

  type ValueType >: PointType.type <: TypeCase
  type Value >: PointValue <: ValueCase

  lazy val point: Decoder[Point] =
    Decoder.instance(expectedType = PointType) {
      case PointValue(p) => Right(p)
    }
}
```

The two `type` lines let other traits contribute cases too. The lower bound `>:` includes our case. The upper bound `<:` keeps all cases within Decval’s base class.

`Decoder.instance` builds a decoder from a partial function. Decval reports a type mismatch for a case it doesn’t handle. The one-argument `TypeCase` constructor leaves text parsing unsupported.

## Mix it with another block

```scala
object spatial extends Points with Strings

val location = Point(x = 12.5, y = 3.0)
val raw = spatial.PointValue(point = location)
val decoded = spatial.point.decode(raw)
```

`decoded` is `Right(Point(12.5, 3.0))`. The same model can now represent both place names and points.
