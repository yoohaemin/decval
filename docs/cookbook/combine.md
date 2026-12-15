# Build one value from two sources

<p class="learning-goal">We introduce composition, where independent loaders cooperate to supply one field.</p>

A client needs an endpoint. The deployment supplies its host, and a JSON file supplies its port. The client can ask for both as a single value.

## Declare what the client needs

Use [decval-jsoniter](../reference/modules). Both the case class and the trait belong to our application.

```scala
import decval.*

case class Endpoint(host: String, port: Int)

trait Client[F[+_]] {
  def endpoint: F[Endpoint]
}
```

## Load the two parts

Our sample environment answers a request for `HOST` with a string. The file holds a number. Each source uses its own decoder.

```scala
val env = flatModel.source[Resolved](
  label = "Environment"
)(
  lookup = keys => Right(Map("HOST" -> "api.example"))
)

val file = jsoniterJsonModel.documentSource[Resolved](
  label = "client.json"
)(
  document = Right("""{"port":443}""")
)

val host = env(key = "HOST").load(decoder = flatModel.string)
val port = file(key = "port").load(decoder = jsoniterJsonModel.int)
```

## Assemble the endpoint

Decval’s `zipWith` method builds one loader from two. Once both reads succeed, it passes their values to our function in order. Scala supplies `Endpoint.apply`, the function that constructs our case class.

```scala
val instructions = new Client[DirectAccess.Loader] {
  def endpoint = host.zipWith(other = port)(
    combine = Endpoint.apply
  )
}

val plan = LoadPlan.of[Client](blueprint = instructions)
val result = plan.direct().map(_.value.endpoint)
```

The result is `Right(Endpoint("api.example", 443))`. Try replacing the JSON document with `{}`. The whole endpoint is now missing. For a default port, [add a fallback](../tutorial/port#use-a-default-only-when-missing) to the port loader before combining it with the host.

The plan lists both inputs. [Inspection](../reference/errors#combining-loaders) currently reports only the left location, so the report will show Environment and omit the value.
