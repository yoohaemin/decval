# Load an existing Scala value

<p class="learning-goal">We introduce a native cell for a value your code has already constructed.</p>

An image library has already decoded a logo. We want to supply it directly to a screen.

## Name the value

Use [decval-core](../reference/modules). The case class belongs to our application. The `cell` method creates a description of one typed value with one source key.

```scala
import decval.*

case class Logo(width: Int, height: Int)
val image = Logo(width = 64, height = 32)

val logo = nativeModel.cell[Logo](label = "Station logo")
val bundled = logo.source[Resolved](read = Right(image))
```

## Use the same cell to load it

```scala
trait Screen[F[+_]] {
  def artwork: F[Logo]
}

val screen = new Screen[DirectAccess.Loader] {
  def artwork = logo.load(source = bundled)
}

val plan = LoadPlan.of[Screen](blueprint = screen)
val result = plan.direct().map(_.value.artwork.width)
```

The result is `Right(64)`. Keep the `logo` instance. A second cell with the same label has its own identity. For a supplier that changes over time, [refresh the cell](./refresh).
