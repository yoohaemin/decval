# Build several plans from one blueprint type

<p class="learning-goal">We introduce a plan factory that lets the compiler derive a shape once.</p>

Two flight displays show different airports. Both need an airport code. Each display gets its own source.

## Give the blueprint a name

Use [decval-core](../reference/modules). We define the shape and a concrete Scala class for its blueprint.

```scala
import decval.*

trait Display[F[+_]] {
  def airport: F[String]
}

val code = nativeModel.cell[String](label = "Airport code")

final class Airport(codeAtStartup: String)
    extends Display[DirectAccess.Loader] {
  private val input = code.source[Resolved](
    read = Right(codeAtStartup)
  )

  def airport = code.load(source = input)
}
```

## Put the macro in one method

`LoadPlan.of` is a macro. Scala generates the code for a plan wherever you call it. Our factory is an ordinary Scala method, so the compiler sees just one call to the macro.

```scala
def plan(blueprint: Airport) =
  LoadPlan.of[Display](blueprint = blueprint)
```

Use the concrete `Airport` parameter type so Decval can see the precise loader types. Leave the method non-inline. If several files need it, put it in a shared object.

## Build a plan for each display

```scala
val arrivals = plan(
  blueprint = new Airport(codeAtStartup = "HND")
)
val departures = plan(
  blueprint = new Airport(codeAtStartup = "LHR")
)

val first = arrivals.direct().map(_.value.airport)
val second = departures.direct().map(_.value.airport)
```

The results are `Right("HND")` and `Right("LHR")`. Each call builds a fresh plan with its own input. If the blueprint stays the same, you can keep one plan and load it repeatedly.
