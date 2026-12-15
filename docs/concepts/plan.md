# Plan

<p class="learning-goal">How do we see what Decval will read before we run the load?</p>

When a service starts, you might want to know which settings it can read before it contacts any source. A plan separates examining the instructions from running them.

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

val instructions = new ServerSettings[DirectAccess.Loader] {
  def port = settingsSource(key = "port")
    .load(decoder = flatModel.int)
}
```
:::

## Inspect the field names

The setup defines a one-field blueprint called `instructions`. `LoadPlan.of` is an inline macro. At compile time it generates the code that constructs a `LoadPlan` instance.

```scala
val plan = LoadPlan.of[ServerSettings](
  blueprint = instructions
)

val names = plan.declarations.map { declaration =>
  declaration.field
}
```

`names` is `Vector("port")`. No lookup was needed.

## Execute the plan

Each call to `direct()` runs the plan. Here we extract the port from each successful load.

```scala
val first = plan.direct()
val second = plan.direct()

val ports = Vector(first, second).map { result =>
  result.map(loaded => loaded.value.port)
}
```

Both results are `Right(8080)` because the map is fixed. A changing source could give different answers. The plan keeps the instructions, while the source controls how fresh the data is.

[See the full list of plan operations →](../reference/plans#plan-operations)
