# Blueprint

<p class="learning-goal">How do we give each field in a shape its own loader?</p>

A trait can say that a server needs a port without knowing where to find it. Something still has to connect that declaration to an actual read. A **blueprint** is your implementation of the trait with loaders in place of plain values.

::: details Example setup (Decval Core)
```scala
import decval.*

trait ServerSettings[F[+_]] {
  def port: F[Int]
}

val settings = Map("port" -> "8080")

val settingsSource = flatModel.source[Resolved](
  label = "Hardcoded"
)(
  lookup = keys => Right(settings)
)
```
:::

## Build the instruction

The setup declares `ServerSettings` with one field, `port`. This loader knows how to obtain an integer from our map.

```scala
val readPort = settingsSource(key = "port")
  .load(decoder = flatModel.int)
```

## Assign it to a field

Here `ServerSettings` is the shape. `instructions` is an instance of that trait using the plain Scala loader type alias.

```scala
val instructions = new ServerSettings[DirectAccess.Loader] {
  def port = readPort
}
```

The compiler checks that `port` returns a loader for an integer. Adding a new required field to `ServerSettings` would also require supplying its loader here.

## Use the blueprint

The macro takes this ordinary Scala object and generates the code that assembles its fields into a plan.

```scala
val plan = LoadPlan.of[ServerSettings](
  blueprint = instructions
)
```

A test can pass a different blueprint for the same shape. The code consuming `ServerSettings[Resolved]` stays the same.
