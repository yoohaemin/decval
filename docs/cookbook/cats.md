# Load with Cats Effect

<p class="learning-goal">We introduce an effectful source that reads data each time a Cats Effect program runs.</p>

An image service supplies the current banner title as an `IO[String]`. We want a plan that works inside the same application.

## Describe the read

Use [decval-cats](../reference/modules). `IO` is Cats Effect’s type for a program you can run later. `IOAccess` is Decval’s adapter for that type. Its `given` import lets Scala find the adapter.

```scala
import decval.*
import cats.effect.IO
import IOAccess.given

val fetchTitle: IO[String] = IO.pure("Departures")
val title = nativeModel.cell[String](label = "Banner")
val source = title.source[IO](read = fetchTitle.attempt)
```

`title` is a cell describing one Scala value. The `attempt` method turns a failed `IO` into a `Left` the source can report.

## Run inside IO

Our `Board` trait needs one string. Its implementation uses the adapter’s loader type alias.

```scala
trait Board[F[+_]] {
  def heading: F[String]
}

val instructions = new Board[IOAccess.Loader] {
  def heading = title.load(source = source)
}

val plan = LoadPlan.of[Board](blueprint = instructions)
val program = plan.direct().map { result =>
  result.map(_.value.heading)
}
```

Run `program` in your `IOApp` to get `Right("Departures")`. The first `map` acts on `IO`. The inner `map` extracts the title on a successful load. For many requests to one client, [batch them with Fetch](./fetch).
