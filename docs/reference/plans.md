# Shapes and plans

You write a trait to name the fields you need. You implement it once to explain how to load them. Decval uses that implementation to build an object you can run.

## Shape

A **shape** is a Scala trait you define to describe the values you need. This example nests one shape inside another. `ServerSettings` declares a port, and `App` uses `ServerSettings` twice to give the public and admin servers their own ports.

```scala
trait ServerSettings[F[+_]] {
  def port: F[Int]
}

trait App[F[+_]] {
  def server: ServerSettings[F]
  def admin: ServerSettings[F]
}
```

A **field** is a member such as `port`. Its type uses `F`, a type parameter that takes one type argument. By choosing what to put in place of `F`, you can use the same trait on both sides of a load.

| Type | What `port` returns |
| --- | --- |
| `ServerSettings[DirectAccess.Loader]` | An instruction to load an integer in plain Scala |
| `ServerSettings[ZIOAccess.Loader]` | An instruction to load an integer with ZIO |
| `ServerSettings[Resolved]` | An `Int` |

Use an unsealed trait without constructor parameters. The `+` means the type parameter of `F` is covariant. Decval defines the type alias `Resolved[A] = A`. The adapter objects `DirectAccess` and `ZIOAccess` each supply a `Loader` type alias for their way of reading data.

**Nest** shapes when two groups need their own values. The example above declares `server.port` and `admin.port`. **Extend** a shape when consumers share the same field.

## Blueprint

A **blueprint** is an instance of your shape with a loader for each field. This example shows how to assign an existing [loader](./errors) named `readPort` to the `port` field of `ServerSettings`.

```scala
val instructions = new ServerSettings[DirectAccess.Loader] {
  def port = readPort
}
```

`ServerSettings` names the trait. `ServerSettings[DirectAccess.Loader]` is the type of the blueprint. `instructions` is the value you pass to Decval.

## Plan operations

A **plan** is an instance of the `LoadPlan` class. `LoadPlan.of` is an inline macro on its companion object. At compile time it examines the shape and generates code to build the plan. At runtime that code selects the loaders once.

Here we build a reusable plan for `ServerSettings` from the `instructions` blueprint above.

```scala
val plan = LoadPlan.of[ServerSettings](blueprint = instructions)
```

| Operation | Result |
| --- | --- |
| `LoadPlan.of` | Macro that builds a plan for the selected shape |
| `plan.declarations` | A `val` holding a vector of `FieldDeclaration` records, one for each field |
| `plan.dependencies` | A `val` holding a vector of `SourceKey` records for possible reads |
| `plan.directDetailed()` | Runs the same loaders and keeps the [field for each failure](./errors#handling-rejection) |
| `plan.direct()` | Method that runs the loaders and returns errors or a `Loaded` result in the chosen effect |
| `plan.validate(check)` | Method returning a new plan with a check that runs after a successful load |

`Loaded[A]` is a case class. For the plan above, its `value` field has type `ServerSettings[Resolved]` and its `resolutions` field contains the [provenance](./sources#inspection) of each loaded field.

A blueprint can implement a larger trait than a consumer needs. Pass the smaller parent trait to `LoadPlan.of` to exclude unrelated fields from the read.

## Check related values

Suppose your public server and admin server both listen on the same address. Each needs a valid port, and the two ports must be different.

| Public port | Admin port | What happens |
| --- | --- | --- |
| `8080` | `9090` | Both servers can use their chosen ports. |
| `8080` | `8080` | Each port is valid on its own, but both servers want the same port. |
| `8080` | `99999` | The admin port is outside the allowed range. |

A [port decoder](../tutorial/port#check-the-number) can catch `99999` by looking at one number. To catch the conflict in the second row, you need both numbers.

### Write the rule

The `App` trait at the top of this page groups both servers. With `App[Resolved]`, your function can compare their ports as ordinary Scala integers. The following method returns one message if the ports match and an empty vector otherwise.

```scala
def checkPorts(app: App[Resolved]): Vector[String] = {
  if (app.server.port == app.admin.port) {
    Vector("Choose different ports for both servers")
  } else {
    Vector.empty
  }
}
```

### Ask Decval to run it

The `validate` method creates a new plan with an extra check. For this example, `plan` stands for a plan of the larger `App` shape. We’ll pass its loaded settings to `checkPorts` and run the new plan, `checked`. The original plan stays unchanged.

```scala
val checked = plan.validate(
  check = loaded => checkPorts(app = loaded.value)
)

val result = checked.direct()
```

Each time you run `checked.direct()`, Decval loads the fields first. If a field fails to decode, Decval returns the field errors and skips `checkPorts`.

When all fields load, Decval passes the assembled settings to your rule. With `8080` and `9090` the empty vector means success, so you get `Right(loaded)`. With two `8080`s you get `Left` containing your conflict message. The check never changes either port.

## Generated shapes

`LoadPlan.of` implements the shape and each group with a class it generates at the call site, so a
loaded value is an ordinary instance. A shape may hold concrete defs, vals, lazy vals and objects,
which already see the loaded fields (abstract vals included, since they are set before any of the shape's initializers run), and may define `toString`, `hashCode` and `equals`; otherwise a
loaded value prints as `ServerSettings(loaded)`, never its values, and compares by identity. A shape cannot
be sealed, take parameters, or require a self-type it does not satisfy itself.

Use a named blueprint class for large shapes to avoid deep anonymous refinements. A custom error type `E` can be expressed with `Load[F, E]`. A narrower field annotation preserves its error type in the plan’s error union.

`plan.map(f)` transforms a successful value while retaining its original provenance. Use `validate` when a transformation can reject the load. Both run in declaration order and stop at the first rejection.

`LoadPlan.independent` runs an effect on each load without a source inventory. It records no resolutions.
