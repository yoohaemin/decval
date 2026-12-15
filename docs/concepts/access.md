# Access

<p class="learning-goal">How should the application run its reads?</p>

A label on disk and a label from a remote service can both be strings. Reading one may be immediate. Reading hundreds over a network may call for batching.

**Access** is Decval’s `Access[F]` trait. An instance tells Decval how to combine reads in `F`. An **effect** is the form a computation takes, such as a ZIO program. A query can describe requests to collect before sending them.

## Keep the requirement fixed

Our code declares a label. The trait says nothing about network calls.

```scala
import decval.*

trait Legend[F[+_]] {
  def label: F[String]
}
```

## Choose how to run it

With [decval-core](../reference/modules), `DirectAccess` is already available. Its `Loader` type alias describes a read that produces a plain result when the plan runs.

```scala
val title = nativeModel.cell[String](label = "Title")
val local = title.source[Resolved](read = Right("Radar"))

val instructions = new Legend[DirectAccess.Loader] {
  def label = title.load(source = local)
}

val plan = LoadPlan.of[Legend](blueprint = instructions)
val result = plan.direct().map(_.value.label)
```

Here `result` is `Right("Radar")`. The return type of `direct()` depends on the access chosen for the blueprint.

| If reads should… | Choose | What `direct()` gives you |
| --- | --- | --- |
| Finish immediately | `DirectAccess` | An `Either` |
| Run in a service | [ZIOAccess](../cookbook/zio) or [IOAccess](../cookbook/cats) | An effect producing an `Either` |
| Combine independent requests | [ZQueryAccess](../cookbook/zquery) or [FetchAccess](../cookbook/fetch) | A query producing an `Either` |

## When does batching help?

Suppose three fields ask one directory for `north`, `south` and `north`. A batching adapter can ask once for both distinct keys. A fallback that depends on the first answer must wait.

A **query runner** implements `QueryRunner`. Its `run` method turns a query into an effect for your application. A [view](../reference/views) can run that conversion for you.

The **shape** describes what you need. The **model** describes the raw data. **Access** determines how the reads run.
