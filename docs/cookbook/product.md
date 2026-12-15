# Decode a case class

<p class="learning-goal">We introduce a product decoder that turns an entire object into one Scala value.</p>

A timetable always names the station. The platform may be announced later. We want a single value that captures both facts.

## Describe the result

Use [decval-jsoniter](../reference/modules). `Stop` is our case class. Decval’s `product` method takes a tuple of decoders in constructor order. Scala checks that their result types match the fields.

```scala
import decval.*

case class Stop(code: String, platform: Option[Int])

val stop = jsoniterJsonModel.product[Stop](
  decoders = (
    jsoniterJsonModel.string,
    jsoniterJsonModel.option(inner = jsoniterJsonModel.int)
  )
)
```

## Decode a document

`parseJson` constructs raw values. `flatMap` runs the decoder only if parsing succeeds.

```scala
def read(document: String) =
  jsoniterJsonModel.parseJson(text = document)
    .flatMap(stop.decode)

val result = read(document = """{"platform":4,"code":"NRT"}""")
val pending = read(document = """{"code":"NRT"}""")
```

`result` is `Right(Stop("NRT", Some(4)))`. The order of JSON members doesn’t matter because Decval looks them up by name.

## What can be missing?

`pending` is `Right(Stop("NRT", None))`. Inside a product, `option` accepts both an omitted member and an explicit `null`. A present value must still pass the inner decoder. For example, `"platform":"four"` fails.

The station code is required. Unknown members also fail, so misspelling `platform` as `platfrom` won’t silently give you `None`.

When you [read a key directly](./optional), an absent key can trigger a fallback before any decoder runs.
