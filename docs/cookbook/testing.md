# Substitute a source in a test

<p class="learning-goal">We introduce a test fixture that exercises the same blueprint as the running application.</p>

A timetable test should be able to set its own station without changing the process environment.

## Accept the source as an argument

Use [decval-core](../reference/modules). Our `stationPlan` method owns the key and decoder. Its parameter accepts any plain source of the text model.

```scala
import decval.*

trait Station[F[+_]] {
  def name: F[String]
}

def stationPlan(source: flatModel.Source[Resolved]) = {
  val station = new Station[DirectAccess.Loader] {
    def name = source(key = "station")
      .load(decoder = flatModel.string)
  }

  LoadPlan.of[Station](blueprint = station)
}
```

## Supply test data

The production caller can pass an environment source. Our test uses a map with one known entry.

```scala
val fixture = flatModel.source[Resolved](
  label = "Fixture"
)(
  lookup = keys => Right(Map("station" -> "Ueno"))
)

val plan = stationPlan(source = fixture)
val result = plan.direct().map(_.value.name)

assert(result == Right("Ueno"))
```

Try an empty map and assert that the result equals `Left(Vector(Missing("name")))`. The missing field carries the Scala name `name`, even though the lookup key is `station`.
