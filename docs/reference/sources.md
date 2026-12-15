# Sources and decoders

A source answers “where do I read?” A decoder answers “what should this become?” The [model](./models) defines the Scala types they share.

## Locations

A **source** is an instance of a model’s `Source` class, which extends Decval’s abstract `Source` class. A **key** is the string identifying a value in that source. A **label** is a string you choose for reports. It has no effect on priority.

A **location** is the object returned by a source’s `apply` method. In Scala, `env(key = "HTTP_PORT")` calls that method. The location remembers the source and key. Its `load` method accepts a decoder and returns a [loader](./errors).

Each location chooses its own key. Suppose the environment variable is `HTTP_PORT` and the file uses `server.port`. Both can supply the same application field. Here `env` is a flat source and `file` is a JSON source.

```scala
val fromEnv = env(key = "HTTP_PORT").load(decoder = flatModel.int)
val fromFile = file(key = "server.port").load(decoder = jsonModel.int)

val port = fromEnv.orElse(next = fromFile)
```

## Literal keys

Decval passes the string to the source unchanged. A flat source looks up the exact key `"server.port"`. A JSON document source follows `server` to its `port` field. A HOCON source interprets the string using Typesafe Config’s path syntax.

## Decoding

A **decoder** is an instance of a model’s `Decoder[A]` class. The type parameter `A` is what you get after a successful conversion. For example, `flatModel.int` is a built-in `lazy val` of type `flatModel.Decoder[Int]`.

The `emap` method builds a new decoder from an existing one and a function that returns either a `DecodeError` or a value. `DecodeError` is an enum. [See a range check](../tutorial/port#check-the-number).

The `option` method wraps a decoder to accept nulls. For example, `option(string)` decodes JSON null as `None`. In flat text, `null` is a string and decodes as `Some("null")`.

- Inside a [product](../cookbook/product), an omitted member with an `option` decoder is decoded just like a null. Any `emap` refinement on that decoder still runs.
- At a [source location](./errors), a missing key skips decoding entirely. The loader can try another source with `orElse` or return `None` with `optionalIfMissing`.

## Inspection

**Provenance** is information about where each value came from. A successful `Loaded` record has two fields. `value` holds your application data. `resolutions` is a vector of `ResolvedField` records. Each pairs a `FieldDeclaration` with a `Resolution` containing the source key, optional recorded value, metadata and optional version.

`Inspection.safe` is a method on the `Inspection` object. It returns a vector of `InspectedField` records. Their `value` field uses the `InspectedValue` enum, whose `render` method produces text for reports.

The `sensitive` and `unrecorded` methods each return a new location. Call them before `load`.

| Location option | Effect on inspection |
| --- | --- |
| Default | Recorded values can be rendered |
| `.sensitive` | Redacted unless the exact field is explicitly allowed |
| `.unrecorded` | Only metadata is available, even with an allowlist |

Two fields can use the same key on the same source object. Within a load or store manager, the strictest setting for that key applies to both fields, even if one uses the key only as a fallback. An allowlist reveals only the named field. If either declaration uses `.unrecorded`, neither field shows the value in a report.

Separate plans and separate source objects have their own declarations. Mark a sensitive location wherever you use it. Keep raw values and resolutions in trusted code. Use `Inspection.safe` for a report and `InspectedValue.render` to display a result. [Build a report](../tutorial/run#check-where-each-field-came-from).

## Decoder catalog

| Input | Available decoders |
| --- | --- |
| Scalars | `string`, `boolean`, `int`, `long`, `short`, `byte`, `bigInt`, `bigDecimal`, `float`, `double` |
| Text | `uuid`, `uri`, `path`, `inetAddress` (literal addresses only), `enumOf` for singleton enums |
| Arrays | `vector`, `list`, `nonEmptyVector`, `set` |
| Objects | `mapOf` with `stringKey` or `intKey`, `product` for case classes |
| Binary | `bytes` for an immutable vector, `byteArray` for a fresh copy |
| Time | `localDate`, `localDateTime`, `localTime`, `offsetDateTime`, `zonedDateTime`, `instant`, `zoneId`, `javaDuration`, `finiteDuration` |
| ZIO blocks | `chunk`, `nonEmptyChunk`, `duration`, `byteChunk` |

Each model exposes the decoders provided by its blocks. Use `Decoder.instance` to build a decoder for a new type. Use `emap` to refine an existing decoder. Management writes take model values directly.
