# Batch reads with Fetch

<p class="learning-goal">We introduce request batching in Fetch, so independent fields can share a single lookup.</p>

Three labels come from one remote directory. Two labels use the same key. How many calls will the directory receive?

## Record the requests

Use [decval-fetch](../reference/modules). Our `directory` map stands in for a client. Each run records the requested keys in a fresh Cats Effect `Ref`.

```scala
import decval.*
import cats.effect.{IO, Ref}
import FetchAccess.given

val directory = Map("north" -> "N", "south" -> "S")
type Calls = Ref[IO, Vector[Vector[String]]]
```

## Answer one batch

`FetchAccess` is Decval’s Fetch adapter. Its `source` method passes our function a `Vector[String]` of requested keys. We wrap each match in `StringValue`, the model’s raw text type, then `SourceValue`, Decval’s record for a source entry.

```scala
def makeSource(calls: Calls) =
  FetchAccess.source(model = flatModel)(
    label = "Directory"
  )(
    batch = keys => calls.update(_ :+ keys.sorted).map { _ =>
      directory.collect {
        case (key, text) if keys.contains(key) =>
          val raw = flatModel.StringValue(value = text)
          key -> SourceValue(value = raw)
      }
    }
  )
```

## Ask for three labels

Our `Compass` trait names the fields. The blueprint uses the adapter’s `Loader` type alias so the plan can collect independent reads into a query.

```scala
trait Compass[F[+_]] {
  def top: F[String]
  def bottom: F[String]
  def heading: F[String]
}

def planFor(labels: flatModel.Source[FetchAccess.Query]) = {
  def label(key: String) =
    labels(key = key).load(decoder = flatModel.string)

  val instructions = new Compass[FetchAccess.Loader] {
    def top = label(key = "north")
    def bottom = label(key = "south")
    def heading = label(key = "north")
  }

  LoadPlan.of[Compass](blueprint = instructions)
}
```

## Count the calls

The three fields share one source. After the query runs, read the recorded requests to see which keys traveled together.

```scala
val program = for {
  calls <- Ref.of[IO, Vector[Vector[String]]](Vector.empty)
  labels = makeSource(calls = calls)
  query = planFor(labels = labels).direct()
  result <- FetchAccess.run(plan = query)
  requests <- calls.get
} yield result.map { loaded =>
  val values = loaded.value
  (values.top, values.bottom, values.heading, requests)
}
```

Run `program` in a Cats Effect application. Creating the `IO` leaves the directory untouched. Fetch schedules the reads when that effect runs.

## Run the example

Create `Compass.scala` with the [Scala CLI directives](../reference/modules) at the top. Replace `decval-core` with `decval-fetch`. Paste the snippets in order, add this entry point and run `scala-cli run Compass.scala`.

```scala
object Main extends cats.effect.IOApp.Simple {
  def run: IO[Unit] = program.flatMap(IO.println(_))
}
```

The program prints `Right((N,S,N,Vector(Vector(north, south))))`. The outer vector contains one request. Its two keys show that the fields that needed `north` shared a read.

To compare another adapter, [pick the same example in a different runtime](./#loading-efficiently).
