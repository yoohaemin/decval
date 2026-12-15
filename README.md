# Decval

Decval is a Scala 3 library for declaring the values an application needs and loading them from different sources. A value can change over time, like a feature flag or an exchange rate, without depending on a particular customer or request.

**This is an early milestone.** The API may change.

## Try Decval

Save this example as `Port.sc`. The server needs an integer port. A deployment can set `SERVER_PORT` to override the default.

```scala
//> using scala "3.9.0"
//> using dep "com.yoohaemin::decval-core:0.1.0-M1"

import decval.*

trait ServerSettings[F[+_]] {
  def port: F[Int]
}

val environment = flatModel.source[Resolved](
  label = "Environment"
)(
  lookup = keys => Right(sys.env)
)

val configuredPort = environment(key = "SERVER_PORT")
  .load(decoder = flatModel.int)

val instructions = new ServerSettings[DirectAccess.Loader] {
  def port = configuredPort.orElse(
    next = Loader.constant(label = "Default", value = 8080)
  )
}

val plan = LoadPlan.of[ServerSettings](blueprint = instructions)

plan.directDetailed() match {
  case Right(loaded) => println(loaded.value.port)
  case Left(issues) => println(LoadErrors.fromIssues(issues = issues))
}
```

Run it with [Scala CLI](https://scala-cli.virtuslab.org/) and JDK 21.

```sh
scala-cli run Port.sc
SERVER_PORT=9090 scala-cli run Port.sc
SERVER_PORT=eight scala-cli run Port.sc
```

With `SERVER_PORT` unset, the first run prints `8080`. The second prints `9090`. The third reports a decoding error because `orElse` uses the default only when the key is missing.

## Installation

Start with `com.yoohaemin::decval-core`. All modules target Java 17. Core needs only Scala and the JDK. See [installation and modules](https://yoohaemin.github.io/decval/reference/modules.html) for Scala CLI, sbt and Mill.

| Additions | Modules |
| --- | --- |
| Configuration formats | `decval-typesafe`, `decval-jsoniter` |
| Versioned settings | `decval-storage`, `decval-management` |
| Effect integrations | `decval-zio`, `decval-cats` |
| Batched reads | `decval-zquery`, `decval-fetch` |

## Documentation

- [Getting started](https://yoohaemin.github.io/decval/getting-started.html) walks through a single value.
- [Overview](https://yoohaemin.github.io/decval/overview.html) shows how the concepts fit together.
- [Tutorial](https://yoohaemin.github.io/decval/tutorial/) builds a flight tracker in five steps.
- [Cookbook](https://yoohaemin.github.io/decval/cookbook/) groups independent recipes by task, from reading JSON to batching requests and validating edits.
- [Reference](https://yoohaemin.github.io/decval/reference/) covers the API and its guarantees.

To browse the site locally, use Node.js 22.13 or newer and run `npm ci` followed by `npm run dev` in `docs/`.

## Development

With JDK 21, run `./mill __.test` to test the library and compile the tutorial examples.
Run `./mill __.publishLocal` to install the modules locally.

The [runnable examples](examples/src/decval/examples) cover environment overrides, feature flags, managed settings, batched lookups and Kubernetes configuration. Try one with `./mill examples.runMain decval.examples.runTwelveFactor`.

## License

[Mozilla Public License 2.0](LICENSE)
