# Store JSON numbers as doubles

<p class="learning-goal">We introduce the difference between storing a number and decoding it for a field.</p>

A telemetry feed sends millions of approximate measurements. You want the parsed tree to hold binary floating-point numbers. Where does that choice belong?

## Choose when to round

For a single `Double` field, use `jsoniterJsonModel.double`. The standard model keeps decimal digits until decoding. To round when parsing, use [decval-jsoniter](../reference/modules) and assemble the JSON traits yourself.

```scala
import decval.*

object telemetry extends Strings
    with DoubleNumbers
    with Booleans
    with Nulls
    with Arrays
    with Objects
    with JsoniterJsonParsing
```

`JsoniterJsonParsing` supplies the parser. The other traits describe the values it builds. Extending `JsonModel` here would select `BigDecimalNumbers` as well. A model can only have one number representation.

## See when digits disappear

Try the first integer above 2⁵³. Ask both models for a decimal result so the only difference is what the parser kept.

```scala
val text = "9007199254740993"

val exact = jsoniterJsonModel.parseJson(text = text)
  .flatMap(jsoniterJsonModel.bigDecimal.decode)

val rounded = telemetry.parseJson(text = text)
  .flatMap(telemetry.bigDecimal.decode)
```

`exact` holds `9007199254740993`. `rounded` holds `9007199254740992`. Decoding as a decimal cannot recover a lost digit. Keep the standard representation for exact identifiers.

The parser rejects numbers that overflow to infinity. Add `JavaTime` if you need date decoders.
