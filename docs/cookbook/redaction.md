# Inspect values safely

<p class="learning-goal">We introduce redaction and recording controls for a load report.</p>

A support screen should show where a private note came from while keeping its contents out of the report.

## Mark the location

Use [decval-core](../reference/modules). The map contains a fictional note. Calling `sensitive` on a location tells Decval to redact its value during safe inspection.

```scala
import decval.*

val notes = flatModel.source[Resolved](
  label = "Dispatch"
)(
  lookup = keys => Right(Map("note" -> "Demo"))
)

trait Shift[F[+_]] {
  def note: F[String]
}

val shift = new Shift[DirectAccess.Loader] {
  def note = notes(key = "note").sensitive
    .load(decoder = flatModel.string)
}
```

## Build a report

`Inspection.safe` returns field records. Each record’s `source` identifies the winning location. Its inspected `value` has a `render` method that respects redaction.

```scala
val plan = LoadPlan.of[Shift](blueprint = shift)
val report = plan.direct().map { loaded =>
  Inspection.safe(loaded = loaded).map { field =>
    (field.field, field.source.ref.label, field.value.render)
  }
}
```

The report contains `("note", "Dispatch", "<redacted>")`. The application still receives the note. Use `unrecorded` to omit it from the resolution itself. [Inspection rules](../reference/sources#inspection) explain how the two options interact.
