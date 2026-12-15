# Models

A **model** is an instance of Decval’s `ValueModel` trait. It defines which kinds of input values a source can supply and provides decoders for turning them into Scala values.

## Choose a built-in model

| What you have | Model instance | Module |
| --- | --- | --- |
| A map of text keys and values | `flatModel` | `decval-core` |
| A tree of JSON values | `jsonModel` | `decval-core` |
| JSON text to parse | `jsoniterJsonModel` | `decval-jsoniter` |
| HOCON text or a Typesafe Config object | `typesafeHoconModel` | `decval-typesafe` |
| A Scala value from your own code | `nativeModel` | `decval-core` |

`jsonModel` defines values such as strings, numbers, arrays and objects. If you start with a document, use a model that also provides a **parser**, a method that reads the document into structured data. [Read a JSON document](../cookbook/json) or [parse HOCON](../cookbook/hocon).

## What belongs to the model?

The model supplies the types used on both sides of a read.

| Name | Meaning |
| --- | --- |
| `flatModel.Value` | The type of a value represented by this model |
| `flatModel.Source[F]` | The model’s source class, for objects that supply those values |
| `flatModel.Decoder[A]` | The model’s decoder class, for objects that produce an `A` |
| `flatModel.int` | A built-in value of type `flatModel.Decoder[Int]` |

A source and its decoder must come from the same model. For example, a text source uses `flatModel.int` and a JSON source uses `jsonModel.int`. Once each produces a loader for an `Int`, you can combine those loaders with [`orElse`](./errors#fallback-and-optional-values).

The [shape](./plans#shape) belongs to your application. Its `port` field can stay the same when you switch from text to JSON.

## When you already have a Scala value

A **cell** is an instance of `nativeModel.Cell[A]` that describes one named Scala value. When a client already returns a `BigDecimal`, you can use the number directly.

This example calls the `nativeModel.cell` factory method to describe an exchange rate and give it a name for reports.

```scala
import decval.*

val rate = nativeModel.cell[BigDecimal](
  label = "exchange-rate"
)
```

The cell’s `source` method wraps the computation that supplies the rate. Its `load` method builds a loader for that source. [See a cell in use](../cookbook/native).

## Define your own model

Suppose a store supplies ordinary JSON values and raw bytes. A **block** is a trait that adds a family of values and its decoders to a model.

This example defines a model called `storeModel` by adding Decval’s `Bytes` block to its `JsonModel` trait.

```scala
object storeModel extends JsonModel with Bytes
```

The resulting model supports the usual JSON values plus the `BytesValue` case class for binary data.

`JsonModel` is a trait you extend to define your own model. `jsonModel` is a top-level `val` holding a ready-to-use instance of that trait. The same convention applies to `FlatModel` and `flatModel`.

Use `storeModel` consistently for both sources and decoders, including `storeModel.int` for ordinary numbers. If you only need to restrict which integers are allowed, [add a decoder check](../tutorial/port#check-the-number) to the existing model instead.

### Choose the raw representation

| Need | Approach |
| --- | --- |
| A subset of supported types | [Compose individual blocks](../cookbook/device) such as `Bytes` and `Booleans`. |
| Floating-point storage | [Use `DoubleNumbers`](../cookbook/double-json) in place of `BigDecimalNumbers`. |
| A new kind of raw value | [Define a block](../cookbook/coordinates) with a `TypeCase`, a `ValueCase` and a decoder. |

`jsonModel.double` converts one field to a `Double`. The model still stores numbers as decimals. The `DoubleNumbers` block rounds during parsing, before any field decoder runs. A model can mix in only one number representation.

## Sharing decoders across models

A decoder block is a trait extending `ValueModel`. A Scala self-type such as `this: Strings & Numbers =>` requires a model to include both blocks. A model without `Objects` cannot use the [product decoder](../cookbook/product).

Define a decoder that depends on another block as a `lazy val` so it works regardless of initialization order. Each model supplies its own instance of the [shared decoder](../cookbook/shared). Load each source with its own decoder before [combining loaders](../cookbook/mixed).

## Text conversion

### Numeric expansion

A short number such as `1e50000000` would need 50 million zeros in plain decimal form. The `bigInt` decoder rejects conversions that would add more than 4,096 padding zeros. This limit applies to expansion. You can still supply a 5,000-digit integer directly or keep a number in decimal form with `bigDecimal`.

### Converting text

`fromText(text, expected)` selects the parser for the declared type. For example, `NumberType` selects the number block. Arrays and objects need a parser that implements `JsonParsing`.

- `flatModel` parses strings as the declared type before decoding. Other raw values pass through.
- `jsonModel` treats a quoted number as a string. Reading it with a number decoder fails.
- `typesafeHoconModel` also decodes strictly. A substitution that supplies text still produces a string.

Use `model.string.emap(refine = parser)` to apply a [custom text decoder](../cookbook/text). The model’s `text` method adapts a value decoder to a `TextDecoder`.

### Parsing documents

`JsoniterJsonParsing` implements strict JSON parsing with bounded nesting. It rejects duplicate keys and passes the original digits to the number block. A parse failure returns a `DecodeError` without the input. The `renderJson` method writes compact JSON.

`TypesafeHoconParsing` supplies `TypesafeConfigSource`. Its `read(config, keys)` method is pure. Its `parse(text)` method resolves substitutions and includes, which can read the environment, files, URLs or the classpath. Run it inside your application’s effect. Both methods return a snapshot or a throwable. Use `source(label, snapshot)` to make that snapshot readable.

Excessive nesting produces a parse failure. The number block receives the original digits. For JSON documents, use `jsoniterJsonModel.parseJson(text = text)`.

### Inspecting declarations

Use `plan.declarations` to see which keys a plan requests and the types its decoders expect. Applications can use that information to generate their own schemas.
