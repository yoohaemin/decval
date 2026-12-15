# Distinguish absence from bad input

<p class="learning-goal">We introduce separate ways to handle a missing key and a JSON null.</p>

A missing caption means “use the station name.” An explicit null means “hide the caption.” We need to tell those requests apart.

## Decide which layer handles each case

Use [decval-jsoniter](../reference/modules). Our outer `Option` describes whether the key exists. The inner one describes whether it contains text.

```scala
import decval.*

trait Display[F[+_]] {
  def caption: F[Option[Option[String]]]
}

val nullable = jsoniterJsonModel.option(
  inner = jsoniterJsonModel.string
)
```

## Run the same rule on different documents

The model’s `option` method accepts null during decoding. The loader’s `optionalIfMissing` method handles an absent key before decoding.

```scala
def read(documentText: String) = {
  val file = jsoniterJsonModel.documentSource[Resolved](
    label = "Display"
  )(
    document = Right(documentText)
  )

  val display = new Display[DirectAccess.Loader] {
    def caption = file(key = "caption")
      .load(decoder = nullable)
      .optionalIfMissing
  }

  val plan = LoadPlan.of[Display](blueprint = display)
  plan.direct().map(_.value.caption)
}

val absent = read(documentText = "{}")
val hidden = read(documentText = """{"caption":null}""")
val invalid = read(documentText = """{"caption":42}""")
```

| Input | Result |
| --- | --- |
| No key | `Right(None)` |
| JSON null | `Right(Some(None))` |
| JSON string | `Right(Some(Some(text)))` |
| Number | `Left` with a decode error |

An unreachable source also fails. [Optionality for unavailable sources](../reference/errors#fallback-and-optional-values) is a separate choice.
