# Combine text and JSON

<p class="learning-goal">We introduce fallback across models that represent the same field differently.</p>

A map gets its zoom level as a JSON number. A deployment can override it with text.

## Keep each decoder with its source

Use [decval-jsoniter](../reference/modules). Our sample environment is empty. `lookup` receives the requested keys and returns a map of available entries.

```scala
import decval.*

val environment = flatModel.source[Resolved](
  label = "Environment"
)(
  lookup = keys => Right(Map())
)

val file = jsoniterJsonModel.documentSource[Resolved](
  label = "map.json"
)(
  document = Right("""{"zoom":7}""")
)
```

The two `load` methods expect decoders from their own model. Both loaders produce an `Int`, so `orElse` can combine them.

```scala
val overrideZoom = environment(key = "ZOOM")
  .load(decoder = flatModel.int)

val defaultZoom = file(key = "zoom")
  .load(decoder = jsoniterJsonModel.int)
```

## Try an override

```scala
trait MapStyle[F[+_]] {
  def zoom: F[Int]
}

val style = new MapStyle[DirectAccess.Loader] {
  def zoom = overrideZoom.orElse(next = defaultZoom)
}

val plan = LoadPlan.of[MapStyle](blueprint = style)
val result = plan.direct().map(_.value.zoom)
```

The empty map gives `Right(7)`. Change `Map()` to `Map("ZOOM" -> "9")` for `Right(9)`. A value of `"nine"` rejects the load. Only a missing key selects the file.
