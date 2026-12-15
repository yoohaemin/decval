# Provide views to ZIO services

<p class="learning-goal">We introduce generated views that give each service its own part of a larger shape.</p>

A sign needs a title. A clock needs a time zone. Both should be checked at startup, but refreshing the sign should only read the title.

## Declare two services’ needs

Use [decval-zio](../reference/modules). We combine two ordinary traits by inheritance.

```scala
import decval.*
import zio.*
import ZIOAccess.given

trait Sign[F[+_]] {
  def title: F[String]
}

trait ClockSettings[F[+_]] {
  def zone: F[String]
}

trait Station[F[+_]] extends Sign[F] with ClockSettings[F]
```

## Build one blueprint

Each cell describes one independently readable value. `UIO` is ZIO’s type alias for an effect with no typed failure.

```scala
val heading = nativeModel.cell[String](label = "Sign")
val region = nativeModel.cell[String](label = "Clock")

val signSource = heading.source[UIO](
  read = ZIO.succeed(Right("Arrivals"))
)
val zoneSource = region.source[UIO](
  read = ZIO.succeed(Right("Asia/Tokyo"))
)

val instructions = new Station[ZIOAccess.Loader] {
  def title = heading.load(source = signSource)
  def zone = region.load(source = zoneSource)
}
```

## Ask for just the sign

`ZIOAccess.views` is a macro that creates a view for the whole trait and each parent. Its `environment` effect checks the whole station before making those views available.

```scala
val views = ZIOAccess.views[Station](blueprint = instructions)
val layer = ZLayer.fromZIOEnvironment(views.environment)

type SignView = View[UIO, Sign[Resolved]]

val display = ZIO.serviceWithZIO[SignView](_.load)
val program = display.provideLayer(layer).map(_.title)
```

The program yields `"Arrivals"`. In a running service, provide the layer once. Subsequent `display` reads use the sign view and skip the clock. [Mapping a whole view](./zio) still reads all its fields.
