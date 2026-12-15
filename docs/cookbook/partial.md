# Load only one module

<p class="learning-goal">We introduce a smaller plan that skips fields another module needs.</p>

A route preview should work while the printer is offline. The application declares both modules together, but only one needs the printer.

## Describe the boundary

Use [decval-core](../reference/modules). Each trait names what a module needs. Our sample map contains only the destination.

```scala
import decval.*

trait Preview[F[+_]] {
  def destination: F[String]
}

trait Printer[F[+_]] {
  def tray: F[Int]
}

trait Ticket[F[+_]] extends Preview[F] with Printer[F]

val input = flatModel.source[Resolved](
  label = "Sample"
)(
  lookup = keys => Right(Map("city" -> "Osaka"))
)
```

## Choose the shape before loading

Both calls use the same blueprint. The type argument to the `LoadPlan.of` macro selects which fields to include.

```scala
val ticket = new Ticket[DirectAccess.Loader] {
  def destination = input(key = "city")
    .load(decoder = flatModel.string)

  def tray = input(key = "tray").load(decoder = flatModel.int)
}

val preview = LoadPlan.of[Preview](blueprint = ticket)
val full = LoadPlan.of[Ticket](blueprint = ticket)
```

## Check what the plan asks for

```scala
val fields = preview.declarations.map(_.field)
val city = preview.direct().map(_.value.destination)
val printJob = full.direct()
```

`fields` contains just `"destination"`. The preview returns `Right("Osaka")`. The full plan reports `Missing("tray")`. Calling `map` on the full plan would still require the tray.
