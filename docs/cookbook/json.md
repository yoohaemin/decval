# Read a JSON document

<p class="learning-goal">We introduce dotted keys for selecting a value inside a nested document.</p>

A station publishes several display options together. We only need the language.

## Supply the document

Use [decval-jsoniter](../reference/modules). `jsoniterJsonModel` is a ready-made JSON model with a parser. Its `documentSource` method asks for text when it reads. The label identifies the source in reports.

```scala
import decval.*

val text = """{"display":{"language":"ja","clock":true}}"""

val file = jsoniterJsonModel.documentSource[Resolved](
  label = "station.json"
)(
  document = Right(text)
)
```

We supply the document ourselves. `Resolved` means the read runs in plain Scala. A real file reader can return a `Left` if it fails.

## Select one leaf

Our `Screen` trait asks for a string. The two parts of the key name the outer object and its member.

```scala
trait Screen[F[+_]] {
  def language: F[String]
}

val instructions = new Screen[DirectAccess.Loader] {
  def language = file(key = "display.language")
    .load(decoder = jsoniterJsonModel.string)
}

val plan = LoadPlan.of[Screen](blueprint = instructions)
val result = plan.direct().map(_.value.language)
```

Expect `Right("ja")`. Try `"display.clock"` instead. The key exists but a boolean cannot satisfy the string decoder. To use both fields together, [decode the object](./product).
