# Modules and installation

A **module** is a separately published library you can add to your build. Its **artifact** is the package your build downloads. Start with `decval-core`. It needs only Scala and the JDK. All modules require Java 17 or newer. The examples use Scala 3.9.0 and JDK 21. All modules use the Maven group `com.yoohaemin` and the same release version.

Choose your build tool below. Each example adds the same Decval Core dependency to your project.

::: code-group
```scala [Scala CLI]
//> using scala "3.9.0"
//> using dep "com.yoohaemin::decval-core:0.1.0-M1"
```
```scala [sbt]
libraryDependencies +=
  "com.yoohaemin" %% "decval-core" % "0.1.0-M1"
```
```scala [Mill]
def mvnDeps = Seq(mvn"com.yoohaemin::decval-core:0.1.0-M1")
```
:::

## Try a snapshot

Successful builds of `master` publish all nine modules as `0.1.0-SNAPSHOT`. This version changes over time. Use a milestone when you need a reproducible build.

For Scala CLI, replace the dependency line above with these two lines.

```scala
//> using repository "https://central.sonatype.com/repository/maven-snapshots/"
//> using dep "com.yoohaemin::decval-core:0.1.0-SNAPSHOT"
```

## Pick a module

Replace `decval-core` in the example with the module you need. Each brings in core transitively. You can combine modules.

| Artifact | Adds |
|---|---|
| `decval-core` | Shapes, sources, decoders, plans, inspection and cache interfaces |
| `decval-typesafe` | HOCON parsing |
| `decval-jsoniter` | JSON text parsing and rendering |
| `decval-storage` | Versioned store contract and in-memory store |
| `decval-management` | Validated writes, overrides and history |
| `decval-zio` | `ZIOAccess`, generated views, refresh loops and ZIO decoders |
| `decval-zquery` | `ZQueryAccess` for batched reads |
| `decval-cats` | `CatsEffectAccess` and `IOAccess` |
| `decval-fetch` | `FetchAccess` for batched Cats Effect reads |

## Imports

An **adapter** is an object that tells Decval how to run work in a particular effect system. An **effect** is the form a computation takes, such as a ZIO value. For ordinary Scala values, `DirectAccess` is the built-in adapter object.

If you use `decval-zio`, the following imports bring Decval, ZIO and the ZIO adapter’s loader into scope.

```scala
import decval.*
import zio.*
import ZIOAccess.{Loader, given}
```

`decval.*` brings Decval’s public names into scope. `zio.*` imports ZIO’s types and methods. The third line imports the `Loader` type alias and the given instances from the `ZIOAccess` object. Scala supplies those instances to methods that require them.

Choose one adapter’s loader and givens per scope. For plain Scala use `import DirectAccess.Loader`.

## Adapter names

[Access](../concepts/access) is the trait for working with an effect. The `QueryRunner` trait adds the ability to execute queries. The `RuntimeAccess` abstract class provides the operations needed for caches.

- `ZIOAccess`, `ZQueryAccess` and `FetchAccess` each name a class and a ready-to-use companion object. The query adapters support batching, where several requests can share one fetch.
- `CatsEffectAccess` is a class for compatible Cats Effect types. `IOAccess` is the object for `cats.effect.IO`.

| Runtime | Individual reads | Batched queries |
| --- | --- | --- |
| ZIO | [ZIOAccess](../cookbook/zio) | [ZQueryAccess](../cookbook/zquery) |
| Cats Effect | [IOAccess](../cookbook/cats) | [FetchAccess](../cookbook/fetch) |

A batching source receives the distinct keys requested from that source in one step. A fallback may need another step. Reuse the source instance across fields. Equal labels alone do not combine requests.
