# Read a custom text format

<p class="learning-goal">We introduce a text decoder for a single value with its own syntax.</p>

A route is stored as `HND/NRT`. We want two airport codes and a clear error when either end is missing.

## Write a parser

Use [decval-core](../reference/modules). `TextDecoder[A]` is a type alias for a function from a string to `Either[DecodeError, A]`. Our `Route` case class defines the result.

```scala
import decval.*

case class Route(origin: String, destination: String)

val route: TextDecoder[Route] = text =>
  text.split("/", -1).toList match {
    case List(a, b) if a.nonEmpty && b.nonEmpty =>
      Right(Route(origin = a, destination = b))
    case _ =>
      Left(DecodeError.Invalid(
        message = "Expected two airports separated by /"
      ))
  }
```

## Connect it to a location

The `emap` method combines two steps into one decoder. First, `flatModel.string` reads a string. Then our `route` function checks its syntax and builds a `Route`.

```scala
val routeDecoder = flatModel.string.emap(refine = route)

val routes = flatModel.source[Resolved](
  label = "Schedule"
)(
  lookup = keys => Right(Map("trip" -> "HND/NRT"))
)

val trip = routes(key = "trip").load(decoder = routeDecoder)
val example = route("HND/NRT")
```

`example` is `Right(Route("HND", "NRT"))`. Try `route("HND/")` to test the error without a source. Use `trip` for a `Route` field in a [blueprint](../concepts/blueprint).
