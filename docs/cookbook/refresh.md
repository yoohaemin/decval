# Refresh a live value

<p class="learning-goal">We introduce validated caching, where a new value replaces the current one only after it passes your checks.</p>

Yesterday's exchange rate was positive. Today the supplier briefly returns zero. How do you keep serving the last good rate until the supplier recovers?

A **live cache** is an object that keeps data in memory between reads. Decval’s `LiveCache` trait defines its operations. **Validated** describes how it accepts updates. Your check runs before readers see a new value.

## Supply a rate

Use [decval-zio](../reference/modules). `Task[BigDecimal]` is a ZIO type alias for an effect that can return a decimal number or fail with a throwable. Here we simulate a supplier that always returns `1.20`.

```scala
import decval.*
import zio.*
import ZIOAccess.given

val fetch: Task[BigDecimal] = ZIO.succeed(BigDecimal("1.20"))
```

## Decide what counts as good

Decval calls your validation function with each new rate. An empty vector means the update is acceptable. The following method rejects zero and negative rates.

```scala
def checkRate(rate: BigDecimal): Vector[String] = {
  if (rate <= 0) {
    Vector("Rate must be positive")
  } else {
    Vector.empty
  }
}
```

## Choose when to retry

`RefreshPolicy` is a trait for deciding when to try again. In this example, `every` creates a policy that waits one minute between reads. Calling `afterFailure` creates a second policy that retries after just five seconds if a read fails.

```scala
val regular = RefreshPolicy.every(interval = 1.minute)
val schedule = regular.afterFailure(delay = 5.seconds)
```

## Start the refresh loop

A **cell** is a description of one named Scala value. `nativeModel.cell` is the Decval method that creates this description. The rate itself lives in the cache.

The following example uses the cell’s `validatedLiveCache` method to bring together three choices. The `read` argument supplies the rate, `policy` sets the schedule, and `check` decides whether to accept it. ZIO’s `either` method makes supplier errors available to the cache.

```scala
val rate = nativeModel.cell[BigDecimal](
  label = "exchange-rate"
)

val makeCache = rate.validatedLiveCache[UIO](
  read = fetch.either
)(
  policy = schedule
)(
  check = checkRate
)
```

Running the `makeCache` effect creates the cache and fetches once. Decval’s `ZIOAccess.keepFresh` method starts a refresh loop that lasts until its ZIO scope closes.

Here we start the loop and return a loader that reads the rate from memory.

```scala
val start = for {
  cache <- makeCache
  _ <- ZIOAccess.keepFresh(cache = cache)
} yield rate.load(source = cache.source)
```

Our example always returns `1.20`. Imagine replacing `fetch` with a supplier that sends these three responses in order.

| Supplier returns | Readers see | Next attempt |
| --- | --- | --- |
| `1.20` | `1.20` | In one minute |
| `0` | `1.20` | In five seconds |
| `1.22` | `1.22` | In one minute |

If the first read fails, there's no previous rate to serve. A retry interval also places no limit on the age of a previously accepted rate. [See cache guarantees](../reference/views).
