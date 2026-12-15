# Batch reads with ZQuery

<p class="learning-goal">We introduce request batching in ZQuery, so independent fields can share a single lookup.</p>

Three labels come from one remote directory. Two labels use the same key. How many calls will the directory receive?

## Record the requests

Use [decval-zquery](../reference/modules). Our `directory` map stands in for a client. A ZIO `Ref` records the keys in each request. We’ll create a fresh one for each run.

```scala
import decval.*
import zio.*
import ZQueryAccess.given

val directory = Map("north" -> "N", "south" -> "S")
type Calls = Ref[Vector[Vector[String]]]
```

## Answer one batch

`ZQueryAccess` is Decval’s ZQuery adapter. Its `source` method passes our function a `Vector[String]` of requested keys. We wrap each match in `StringValue`, the model’s raw text type, then `SourceValue`, Decval’s record for a source entry.

```scala
def makeSource(calls: Calls) =
  ZQueryAccess.source(model = flatModel)(
    label = "Directory"
  )(
    batch = keys =>
      calls.update(_ :+ keys.sorted).as {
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

def planFor(labels: flatModel.Source[ZQueryAccess.Query]) = {
  def label(key: String) =
    labels(key = key).load(decoder = flatModel.string)

  val instructions = new Compass[ZQueryAccess.Loader] {
    def top = label(key = "north")
    def bottom = label(key = "south")
    def heading = label(key = "north")
  }

  LoadPlan.of[Compass](blueprint = instructions)
}
```

## Count the calls

`source` returns a ZIO effect. Each time it runs, it assigns a fresh identity to the source. Create the source once and share it across the three fields so their requests can batch together.

```scala
val program = for {
  calls <- Ref.make(Vector.empty[Vector[String]])
  labels <- makeSource(calls = calls)
  query = planFor(labels = labels).direct()
  result <- ZQueryAccess.run(query = query)
  requests <- calls.get
} yield result.map { loaded =>
  val values = loaded.value
  (values.top, values.bottom, values.heading, requests)
}
```

Run `program` as a ZIO effect. If the directory requires several network pages, your client still needs to split a large batch into pages.

## Run the example

Create `Compass.scala` with the [Scala CLI directives](../reference/modules) at the top. Replace `decval-core` with `decval-zquery`. Paste the snippets in order, add this entry point and run `scala-cli run Compass.scala`.

```scala
object Main extends ZIOAppDefault {
  def run = program.flatMap(result => Console.printLine(result))
}
```

The program prints `Right((N,S,N,Vector(Vector(north, south))))`. The outer vector contains one request. Its two keys show that the fields that needed `north` shared a read.

To compare another adapter, [pick the same example in a different runtime](./#loading-efficiently).
