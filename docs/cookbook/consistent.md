# Keep related values consistent

<p class="learning-goal">We introduce one live cache for fields that must come from the same update.</p>

A display shows a route and its destination. Showing a new route beside the previous destination would send passengers the wrong way.

## Read one snapshot

Use [decval-zio](../reference/modules). Our ZIO `Ref` holds both names in one immutable map. Reading the ref once gives us the whole map.

```scala
import decval.*
import zio.*
import ZIOAccess.given

val morning = Map("route" -> "A", "city" -> "Kyoto")
val evening = Map("route" -> "B", "city" -> "Osaka")

def timetable(state: Ref[Map[String, String]]) =
  flatModel.source[UIO](
    label = "Timetable"
  )(
    lookup = keys => state.get.map(values => Right(values))
  )
```

## Accept both keys together

`validatedLiveCache` creates a cache for the specified keys. Our check rejects an incomplete map. The policy describes a schedule. We’ll refresh manually here.

```scala
val required = Vector("route", "city")

def open(state: Ref[Map[String, String]]) =
  timetable(state = state).validatedLiveCache(
    keys = required,
    policy = RefreshPolicy.every(interval = 1.minute)
  )(
    check = entries => required.filterNot(entries.contains)
  )
```

## Read both fields in one load

Decval captures each live cache once per load. Both methods must read from the same cache instance for that guarantee to apply.

```scala
trait Trip[F[+_]] {
  def route: F[String]
  def city: F[String]
}

def trip(source: flatModel.Source[UIO]) = {
  val fields = new Trip[ZIOAccess.Loader] {
    def route = source(key = "route")
      .load(decoder = flatModel.string)
    def city = source(key = "city")
      .load(decoder = flatModel.string)
  }

  val plan = LoadPlan.of[Trip](blueprint = fields)
  plan.direct().map(_.map(t => (t.value.route, t.value.city)))
}
```

## Try an incomplete update

```scala
val program = for {
  state <- Ref.make(morning)
  cache <- open(state = state)
  _ <- state.set(evening - "city")
  rejected <- cache.refresh
  before <- trip(source = cache.source)
  _ <- state.set(evening)
  _ <- cache.refresh
  after <- trip(source = cache.source)
} yield (rejected.succeeded, before, after)
```

You get `false`, `Right(("A", "Kyoto"))` and `Right(("B", "Osaka"))`. Separate caches can reflect different times. Your supplier must still deliver a coherent snapshot.
