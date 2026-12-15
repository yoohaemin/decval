# Load your first value

<p class="learning-goal">We introduce declarative loading, a way to describe what you need separately from how to get it.</p>

Your settings contain the text `"8080"`. Your server needs the number `8080`. Let’s get from one to the other.

Create `port.sc` and add the snippets in order. The first two lines tell [Scala CLI](https://scala-cli.virtuslab.org/) which Scala version and library to use. We’ll keep the port in a Scala map called `settings`.

```scala
//> using scala "3.9.0"
//> using dep "com.yoohaemin::decval-core:0.1.0-M1"

import decval.*

val settings = Map("port" -> "8080")
```

Each entry in a map pairs a **key** with a **value**. The key is the name you use to look something up. The value is what you get back.

Here, `"port"` is the key. Looking it up in `settings` gives you the value `"8080"`. Both are strings.

## Model · What kind of data do we have?

An environment variable always contains text. A JSON document can contain numbers, booleans and even lists. Decval calls the description of the kinds of values you can work with a **model**.

In Scala, a model is an instance of Decval’s `ValueModel` trait. Here are three [built-in models](./reference/models).

| Model instance | Use it for |
| --- | --- |
| `flatModel` | Text stored under string keys |
| `jsonModel` | A tree of JSON values |
| `nativeModel` | Values already in Scala types |

Our map holds strings, so we’ll use `flatModel`.

[Learn more about models →](./concepts/model)

## Source · Where do we get the data?

Think of a **source** as a read-only map that can fetch values on demand. You give it one or more keys, and it returns the entries it finds.

A source can look up those keys in memory, query a database, or call a remote service. If the read fails, the source can report that failure. That’s different from a successful read that finds no entry for a key.

The following example demonstrates how to create a source from our Scala map using `flatModel.source`. We’ll call this source `settingsSource`.

The `lookup` function receives the exact keys you ask for and returns the entries it finds.

```scala
val settingsSource: flatModel.Source[Resolved] =
  flatModel.source[Resolved](
    // String — names this source in reports.
    label = "Hardcoded"
  )(
    // Vector[String] => Either[Throwable, Map[String, String]]
    // Reads a batch of keys or reports a read failure.
    lookup = (keys: Vector[String]) => {
      // keys lists the names to look up in settings.
      Right(settings)
    }
  )
```

Decval can ask for several keys at once, so `lookup` takes a `Vector[String]`. Here it receives `Vector("port")`. Our map has just one entry, so we return the whole map in `Right` to signal success.

`Resolved` is Decval’s type alias for a plain value. For example, `Resolved[Int]` means `Int`.

[Learn more about sources →](./concepts/source)

## Decoder · How do we interpret the text?

A **decoder** is an object that converts input into a Scala value of a particular type. The example below gives Decval’s built-in integer decoder a local name, `asNumber`. This is the decoder we’ll use to interpret `"8080"`.

```scala
val asNumber: flatModel.Decoder[Int] = flatModel.int
```

[Learn more about decoders →](./concepts/decoder)

## Shape · What does the application need?

A **shape** is a Scala trait you write. Each method declares one field. Here the `ServerSettings` trait declares that our server needs a single integer called `port`.

```scala
trait ServerSettings[F[+_]] {
  def port: F[Int]
}
```

The type parameter `F` lets us use this trait twice. First, `port` will hold an instruction for getting an integer. After the load, it will hold the integer itself.

[Learn more about shapes →](./concepts/shape)

## Loader · How do we get one field?

A **location** pairs a source with a key. A **loader** is an instruction for reading a value from that location.

Here we select `"port"` on `settingsSource`. The location’s `load` method combines that choice with `asNumber` to build the loader `readPort`.

```scala
val location: settingsSource.Location = settingsSource(
  // String — selects the entry to read.
  key = "port"
)

val readPort: Loader[Resolved, FieldLoadError, Int, true] =
  location.load(
    // flatModel.Decoder[Int] — reads the text as an integer.
    decoder = asNumber
  )
```

`settingsSource.Location` belongs to this particular source. Read the four type arguments of `Loader` from left to right.

| Type argument | What it tells us |
| --- | --- |
| `Resolved` | The read runs in plain Scala. |
| `FieldLoadError` | Reading or decoding can fail. |
| `Int` | A successful read gives us an integer. |
| `true` | The key might be missing. |

Scala can infer all four types. We’ve written them out to show what each step produces. Nothing has read the map yet.

[Learn more about loaders →](./concepts/loader)

## Blueprint · Which instruction goes with each field?

A **blueprint** is an instance of your shape whose fields return loaders. `DirectAccess.Loader` is Decval’s loader type alias for plain Scala.

In this blueprint, the `port` method returns the `readPort` instruction we just built.

```scala
val instructions = new ServerSettings[DirectAccess.Loader] {
  def port = readPort
}
```

[Learn more about blueprints →](./concepts/blueprint)

## Plan · How do we run it?

A **plan** is an instance of Decval’s `LoadPlan` class. The `LoadPlan.of` macro checks your blueprint at compile time and generates the code that builds the plan.

Here we use our `ServerSettings` shape and the blueprint named `instructions` to build a plan for the server.

```scala
val plan = LoadPlan.of[ServerSettings](
  // ServerSettings[DirectAccess.Loader]
  // Supplies one loader per field.
  blueprint = instructions
)
```

The plan’s `direct()` method runs the instructions. This example prints the integer if the load succeeds and a message if it fails. On success, `loaded.value` is a `ServerSettings[Resolved]`, so its `port` is an `Int`.

```scala
plan.direct() match {
  case Right(loaded) => println(loaded.value.port)
  case Left(errors)  => println("Could not load the port")
}
```

Run the script.

```sh
scala-cli run port.sc
```

You should see `8080`. Change `"8080"` to `"eight"` and run it again. The integer decoder rejects the text and the script prints `Could not load the port`.

[Learn more about plans →](./concepts/plan)

**Next** · [Build a flight tracker with three modules and five fields](/tutorial/).
