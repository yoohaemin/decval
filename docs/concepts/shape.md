# Shape

<p class="learning-goal">How do we describe what the application needs without deciding where it comes from?</p>

If the server reads `SERVER_PORT` itself, switching to a file requires editing the server. A **shape** lets you declare the requirement separately from that choice.

## Name the requirement

Here `ServerSettings` is a trait you write. It has one field. Nothing in this declaration chooses where the value comes from.

```scala
import decval.*

trait ServerSettings[F[+_]] {
  def port: F[Int]
}
```

`F` is a type parameter. It lets the same trait describe instructions and their results.

## Use the result

This method takes the resolved form of the trait. The alias `Resolved[Int]` means `Int`, so the caller can use the port directly.

```scala
def address(server: ServerSettings[Resolved]): String =
  s"localhost:${server.port}"

val local = new ServerSettings[Resolved] {
  def port = 8080
}

val endpoint = address(server = local)
```

`endpoint` is `"localhost:8080"`. The same method accepts settings loaded from a file or service.

The [blueprint](./blueprint) supplies instructions for the same trait using `ServerSettings[DirectAccess.Loader]`.
