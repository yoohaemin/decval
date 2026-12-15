# Validate related fields

<p class="learning-goal">We introduce a plan check for a rule that depends on more than one field.</p>

The first train must leave before the last train. Either hour can be valid on its own.

## Load the two hours

Use [decval-core](../reference/modules). Both entries are valid integers. Our sample lookup returns the same map for every request.

```scala
import decval.*

val hours = flatModel.source[Resolved](
  label = "Sample"
)(
  lookup = keys => Right(Map("first" -> "20", "last" -> "6"))
)

trait Timetable[F[+_]] {
  def first: F[Int]
  def last: F[Int]
}

val schedule = new Timetable[DirectAccess.Loader] {
  def first = hours(key = "first").load(decoder = flatModel.int)
  def last = hours(key = "last").load(decoder = flatModel.int)
}

val plan = LoadPlan.of[Timetable](blueprint = schedule)
```

## Compare the loaded values

The `validate` method creates a new plan. Its callback gets a `Loaded` record containing the timetable. An empty vector means the rule passed.

```scala
val checked = plan.validate(
  check = loaded => {
    val t = loaded.value
    if (t.first < t.last) Vector.empty
    else Vector("First departure must precede the last")
  }
)

val result = checked.direct()
```

`result` is a `Left` containing the message. Swap the hours and the plan succeeds. A malformed hour fails decoding before Decval calls the rule.
