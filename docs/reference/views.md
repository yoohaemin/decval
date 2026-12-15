# Views and caches

A **view** is an object implementing Decval’s `View[F, A]` trait. It gives a consumer a way to read a value of type `A` in an effect `F`. For example, `View[UIO, Int]` gives a ZIO consumer an effect that reads an integer.

Each read runs the plan. A **cache** is a separate object at the source that keeps data between reads.

## View operations

| Operation | Behavior |
| --- | --- |
| `View.of(plan)` | Factory method on the `View` companion object. It uses an implementation of the `QueryRunner` trait to run the plan in the consumer’s effect. |
| `view.map(f)` | Method returning another view that applies your function to the result. Both views read the same sources. |
| `view.attemptLoad` | Method returning `F[Either[LoadErrors, A]]`. The caller can handle a rejected load. |
| `view.load` | Method returning `F[A]`. A rejected load raises a `RejectedLoad` exception as a defect. |

A `ReloadableView` adds two methods. Each call to `reload` refreshes first, then loads. The `attemptReload` method does the same and reports load errors as data. If a failed refresh keeps the last good value, the load can still succeed. This applies even when the effect is `Resolved`, where the refresh runs immediately on each call.

Calling `map` on a reloadable view preserves both methods. It keeps the same refresh and read scope.

For a plain `LoadPlan[Resolved, E, A]`, Scala infers a `View[Resolved, A]` from `View.of(plan)`. Decval supplies `DirectAccess` as the query runner automatically. Creating the view does no work. Each call to `load` or `attemptLoad` runs the plan immediately.

To avoid loading unrelated fields, select a smaller [shape](./plans) when building the plan.

## Live caches

Call `source.liveCache(keys, policy)` to read a fixed set of keys together. A refresh replaces the whole snapshot. Keys outside that set go straight to the underlying source. Ordinary direct reads request one key at a time.

For per-key expiration or eviction, manage the cache in your application’s lookup function.

### Live refresh

`LiveCache` is a trait. Its `source` method gives you the source to read and its `refresh` method requests an update. The `validatedLiveCache` factory method adds a check before accepting each update. A rejected update counts as a failure.

`RefreshPolicy` is a trait that decides when to try again. Its `next` method receives a `SourceRefresh` record with the last result and consecutive failure count. It returns a case of the `Next` enum, either `After` with a delay or `Stop`.

`RefreshPolicy.every` is a factory method for a fixed interval. The policy’s `afterFailure` method creates a new policy with a different delay after failure.

Each live cache has a `Batch` type that ties its initial read and later refreshes to its policy. The policy’s `contramap` method converts successful batches before the policy sees them. If conversion throws, the policy sees one failure. Pure conversions have no memory of earlier attempts. A source failure skips conversion and keeps its original cause and consecutive count.

The `keepFresh` method on an adapter runs the loop. A ZIO scope controls the lifetime of `ZIOAccess.keepFresh`. A Cats Effect resource controls the lifetime of `IOAccess.keepFresh`. [See the refresh recipe](../cookbook/refresh).

## Consistency during a load

A **load** is one execution of a plan. It captures the in-memory state of each live cache once. If a refresh finishes between reading two fields from that cache, both still see the same state. The next load can see the update.

Independent caches and uncached reads can reflect different times. Pinning a cache never fetches a fallback. If two values must change together, put them in a single live cache and validate the pair before accepting an update.

## Monitoring refreshes

`cache.status` reports the last successful read, which is how old the served data is, the last
attempt, the failed reads in a row, and whether the loop stopped, because the policy returned
`Stop` or threw. `keepFresh(cache, observe)` hands every refresh to `observe` once the cache has
recorded it, for logging and metrics. `observe` sees the raw read, which can hold secrets: log its
outcome, not its value.

## Providing views in ZIO

`View` is invariant in its value on purpose: ZIO's environment returns any entry whose type is a
subtype of the requested one, so a covariant view of an aggregate would also answer a request for
a narrower view, and its reads would run every source of the aggregate.

`ZIOAccess.views[C](blueprint)` builds the views of an aggregate shape at once: `C` itself and
every shape `C` extends (a trait over one `F[+_]`, with fields of its own or inherited), each
from that shape's members only. Its type names every view, so `environment` provides each as a
`View[UIO, V[Resolved]]` in a `ZEnvironment`:

```scala
trait ServerSettings[F[+_]]   { def port: F[Int] }
trait Database[F[+_]] { def url: F[String] }
trait App[F[+_]] extends ServerSettings[F] with Database[F]

val views = ZIOAccess
  .views[App](new AppBlueprint(sources))
  .validate[ServerSettings](server => Vector("privileged port").filter(_ => server.port < 1024))

val layer = ZLayer.fromZIOEnvironment(views.environment) // fails with the startup errors
ZIO.serviceWithZIO[View[UIO, ServerSettings[Resolved]]](_.load)        // reads the port's sources alone
```

`validate[V](check)` registers a check of shape `V` that runs on every load of `V` and of every
view extending `V`, never on others; a rejection makes that load die with `RejectedLoad`.
`environment` is the startup check: it reads the whole of `C` once, runs every check, and fails
with all their errors. Plans in the blueprint use `ZIOAccess.Loader`. The macro generates each
view's plan in its own method, so an aggregate of over a hundred views compiles within the
platform's limits.

`ReloadableView(view, refresh)` is a view whose `reload` runs `refresh` before loading, typically a
live cache's: a consumer that needs a value its own system just wrote reloads on a miss, not on
every read. `map(f)` keeps the capability.
