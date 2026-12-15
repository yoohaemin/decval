# Read settings with ZIO

<p class="learning-goal">We introduce views, which let a service ask for a value without knowing how to load it.</p>

A listener needs a port each time it starts. A **view** is an instance of Decval’s `View[F, A]` trait. In `View[UIO, Int]`, `UIO` describes how the read runs and `Int` is the value it returns.

## Start with a ZIO effect

Use [decval-zio](../reference/modules). An **effect** is a value describing work to run later. ZIO provides the type aliases `Task` for work that can fail with a throwable and `UIO` for work with no typed failure. `ZIO.succeed` is a method that builds a successful effect.

`ZIOAccess` is Decval’s adapter object for ZIO. Importing `given` makes its implementations available to the Scala compiler.

The following example uses `ZIO.succeed` to simulate a read that always returns port `9090`.

```scala
import decval.*
import zio.*
import ZIOAccess.{Loader, given}

val readPort: Task[Int] = ZIO.succeed(9090)
```

In a service, `readPort` could instead be an effect that asks a remote client for the port.

## Give the effect a name in Decval

A **cell** describes one named Scala value. Here we use Decval’s `nativeModel.cell` method to describe an integer called `"Listener port"`. The cell’s `source` method connects that description to the `readPort` effect.

The source expects each read to describe success or failure. ZIO’s `either` method puts the outcome in that form.

```scala
val portCell = nativeModel.cell[Int](label = "Listener port")
val source = portCell.source[UIO](read = readPort.either)
```


## Expose just the port

A **shape** is a trait you write. A **blueprint** implements that trait with loaders. Here the `Listener` shape declares one field, and its blueprint uses `portCell.load` to supply that field. `Loader` is a type alias imported from `ZIOAccess`.

The last line uses the `LoadPlan.of` macro to build a plan for the listener.

```scala
trait Listener[F[+_]] {
  def port: F[Int]
}

val instructions = new Listener[Loader] {
  def port = portCell.load(source = source)
}

val plan = LoadPlan.of[Listener](blueprint = instructions)
```

The listener needs only an integer. This example uses `View.of` to wrap the plan in a view, then calls `map` to create a smaller view that exposes just the port.

```scala
val listener = View.of(plan = plan)
val port: View[UIO, Int] = listener.map { settings =>
  settings.port
}
```

## Read it when needed

The view’s `attemptLoad` method returns a ZIO effect. Here we give that effect the name `currentPort` so the listener can run it whenever it starts.

```scala
val currentPort = port.attemptLoad
```

Running `currentPort` produces `Right(9090)`. Each run reads the source again. If reading is expensive, [refresh a value in the background](./refresh).
