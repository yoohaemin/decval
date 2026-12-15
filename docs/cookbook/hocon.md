# Read HOCON

<p class="learning-goal">We introduce the difference between parsing a document and decoding a value.</p>

## Start with text

HOCON is the text format used by many `application.conf` files. Add [decval-typesafe](../reference/modules). Use a string here so you can try the example without creating a file.

```scala
import decval.*

val text = "server.port = 8080"
```

## Parse the document

**Parsing** means reading text into a structured document. Decval’s `typesafeHoconModel` object contains an adapter object called `TypesafeConfigSource`.

Here we give the adapter a short name and use its `parse` method to read the line of HOCON above.

```scala
val adapter = typesafeHoconModel.TypesafeConfigSource
val parsed = adapter.parse(text = text)
```

`parsed` is a Scala `Either`. A `Left` contains the parsing error. A `Right` contains a `com.typesafe.config.Config` object. We call it a **snapshot** because it holds the settings as they were when we parsed the text.

## Make a source

A **source** supplies values by key. This example uses the adapter’s `source` method to turn a successfully parsed snapshot into a source labeled `"application.conf"`. Scala’s `Either.map` skips this step if parsing failed. The type alias `Resolved` means reads return plain values.

```scala
val sourceResult = parsed.map { snapshot =>
  adapter.source[Resolved](
    label = "application.conf",
    snapshot = snapshot
  )
}
```

`"application.conf"` is a label you supply. Decval reads the snapshot you passed in. It won't open a file with that name.

## Ask for an integer

**Decoding** means turning one value in the document into the Scala type you need. Here we select `server.port` from the source and pass Decval’s integer decoder, `typesafeHoconModel.int`, to `load`. This builds an instruction to read the port.

```scala
val readPort = sourceResult.map { source =>
  source(key = "server.port")
    .load(decoder = typesafeHoconModel.int)
}
```

`readPort` is still an `Either`. A `Right` now holds a loader, an instruction you can give to a [plan](../reference/plans). Running that instruction produces `8080`.

Try changing the text to `"server.port = eight"`. That's valid HOCON, so parsing succeeds. The integer decoder rejects the value when the plan runs. This distinction tells you whether to fix the document's syntax or a particular setting.

## Handle an environment override

HOCON resolves substitutions before Decval runs a decoder. If `server.port = ${?SERVER_PORT}` gets its value from the environment, even `8080` arrives as a string. The integer decoder expects a number.

Keep the numeric default in the file and read the environment separately. The flat model parses text as an integer.

```scala
val env = flatModel.source[Resolved](
  label = "Environment"
)(
  lookup = keys => Right(sys.env)
)

val fromEnv = env(key = "SERVER_PORT")
  .load(decoder = flatModel.int)

val port = readPort.map { fromFile =>
  fromEnv.orElse(next = fromFile)
}
```

Only a missing variable uses the file. An invalid override reports an error.

If the file always supplies text, you can explicitly parse it instead. The `text` method turns the integer decoder into a parser for strings.

```scala
val settings = typesafeHoconModel
val parsePort = settings.text(decoder = settings.int)
val portFromText = settings.string.emap(refine = parsePort)
```

[Learn how a plan runs a loader →](../reference/plans)
