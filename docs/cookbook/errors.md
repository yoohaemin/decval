# Collect multiple errors

<p class="learning-goal">We introduce a load result that reports problems across independent fields together.</p>

An operator should be able to correct a bad number and a missing name in one edit.

## Make two mistakes

Use [decval-core](../reference/modules). Our sample source answers any request with the same map. The map omits `name` and supplies an invalid `count`.

```scala
import decval.*

val input = flatModel.source[Resolved](
  label = "Sample"
)(
  lookup = keys => Right(Map("count" -> "many"))
)

trait Board[F[+_]] {
  def name: F[String]
  def count: F[Int]
}
```

## Keep the field names

The `LoadPlan.of` macro builds a plan for both fields. Its `directDetailed()` method runs the plan once. Each failure comes back in a `LoadIssue` record with the field name and the original error.

```scala
val board = new Board[DirectAccess.Loader] {
  def name = input(key = "name").load(decoder = flatModel.string)
  def count = input(key = "count").load(decoder = flatModel.int)
}

val plan = LoadPlan.of[Board](blueprint = board)
val result = plan.directDetailed()
```

## Report the problems

The `LoadErrors.fromIssues` factory method groups the issues for display. The summary names the source and key to check. It explains what the decoder expected without printing the input. [Keep identifiers and decoder messages safe to display](../reference/errors#what-appears-in-a-summary).

```scala
val problems = result.left.map { issues =>
  val failure = LoadErrors.fromIssues(issues = issues)
  failure.toString
}
```

The left side contains `LoadErrors(name: missing, count: decode failure at Sample[count] (expected number, text is not a valid number))`. The operator can now supply a name and correct the count. A rule that [compares the fields](./related) runs only after both load successfully.
