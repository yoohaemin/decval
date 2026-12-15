# Loaders and errors

A **loader** is an object implementing Decval’s `Loader` trait. It describes how to get one value. A [location’s](./sources#locations) `load` method builds a loader. A plan runs it later.

`LoadResult` is the enum that describes a loader’s answer. Its cases are `Found`, `NotFound` and `Failed`. The distinction controls which alternatives run.

## Fallback and optional values

**Fallback** is a rule for combining loaders. The method that implements it is `Loader.orElse`. You call it on one loader and pass another as the next choice. The result is a new loader.

Suppose `a` and `b` each load an integer. These three methods on `a` handle different outcomes.

- `a.orElse(b)` tries `b` if the key is missing. If `a` finds `7`, you get `7`.
- `a.optionalIfMissing` gives you `None` for a missing key. An unavailable source still fails the load.
- `a.optionalIfUnavailable` gives you `None` when the source can't be reached. A missing key still counts as missing.

Both optional loaders return `Some(7)` when `a` finds `7`. All three expressions report a decode error if `a` finds invalid input.

Order matters. Use `a.orElse(b).optionalIfMissing` to try both sources before accepting absence. Applying `optionalIfMissing` first turns absence into a successful value, so fallback would never see a missing key.

`missingIfNone` is an extension method on loaders that return an `Option`. It unwraps `Some(value)` and treats `None` as missing at the original location. It preserves failures and already missing keys. For example, if a [nullable caption](../cookbook/optional) should use the default for both JSON null and a missing key, use `caption.missingIfNone.orElse(next = defaultCaption)`. A malformed caption still fails.

## Combining loaders

Use [`a.zipWith(other = b)(combine = f)`](../cookbook/combine) when you need both inputs. Decval runs the two loaders independently so batching adapters can request their keys together. Your function receives the left and right values once, only when both succeed.

A failure takes priority over a missing input. If both fail, the left error wins. Otherwise the first missing input makes the combination missing, so a fallback on the combined loader can run. Add a fallback to an individual input if only that part should get a default.

`allOrNone` is a method on the `Loader` companion object. `Loader.allOrNone(a, b)(combine)` builds a loader for two related inputs. The function `combine` is yours. The loader produces `None` if both inputs are absent and `Some` of the combined value if both are present. Partial input counts as missing at the first absent location. A fallback can then run. Without a fallback, a required field reports `Missing`. There’s also a three-input overload.

Both methods declare all the inputs in order. A successful combination keeps the left location and its metadata in the resolution. Inspection shows the location and omits the value. Declare separate fields if you need to inspect each origin.

## Fixed values

`Loader.constant` is a factory method for a value you already have. For example, a [server port](../tutorial/port#use-a-default-only-when-missing) can fall back to a number chosen in code.

```scala
val defaultPort = Loader.constant[Resolved, Int](
  label = "Default",
  value = 8080
)
```

`Resolved` selects plain Scala reads. `Int` is the type of the value. Inside `orElse`, Scala can infer both types. The loader returns the same value on every load. It cannot fail or go missing and adds no keys to the plan’s read dependencies.

Choose a label you can display. Inspection reports the label and leaves the value unavailable. If each load needs to run an effect to get a fresh value, use a [native cell](../cookbook/zio) instead.

## Handling rejection

- `Missing` is a case class naming the required field that had no value.
- `Unavailable` is a case of the `FieldLoadError` enum. It identifies a failed read and carries a `LoadCause` record wrapping the underlying exception.
- `FieldLoadError.Decode` is the other case. It contains the location and a `DecodeError` describing why the decoder rejected the input.
- The `validate` method on a plan can add your own error types after the fields load.

The plan’s `direct()` method returns a Scala `Either` inside the chosen effect. A `Left` carries a vector of problems. A `Right` carries a `Loaded` record.

Use `directDetailed()` when you need to know which field failed. It runs the plan once and returns failures in declaration order. Each `LoadIssue[E]` is a case class. Its `field` is the declared name, such as `Some("server.port")`. A plan-wide check or an independent program has no single field, so you get `None`. Its `error` is the original error of type `E`.

A decoder can point inside a field. The `DecodeError.At` case wraps a cause with one `DecodeSegment`. A `Field` segment names a case class member. An `Index` segment counts from zero. For example, `routes[2].destination` points to the destination of the third route. Follow the nested causes to find the original `Expected` or `Invalid` error.

## What appears in a summary?

Use [`LoadErrors.fromIssues`](../cookbook/errors) to summarize failures. A view returns `LoadErrors` through `attemptLoad` or raises `RejectedLoad` through `load`. Both expose `issues` and the original `errors`. Inspect those raw errors only in trusted code.

A read or decoding failure names the application field and the source label and key that failed. If a fallback fails, the summary points to that fallback. A decoding failure also shows the expected type when known. A missing field has no winning source. Plan-wide validation errors appear simply as `validation failure`.

Treat field names, source labels, keys, decoder path segments and type names as **public identifiers**. They remain visible even when a location is marked `sensitive`. Use declared labels for path segments and keep input data out of them.

A plan shows a `DecodeError.Invalid` message only when the field declares the failing location and no declaration in the plan marks that source and key as sensitive. A sensitive fallback counts even if it never runs. The `unrecorded` option controls value recording only.

**Write decoder messages for public display.** Describe the rule, for example `port must be between 1 and 65535`. Never interpolate input values, dynamic keys or exception messages. Decval cannot redact data embedded in a message you supply.

## Custom loaders

In `Loader[F, E, A, MayMiss]`, `F` is the effect, `E` is the error type and `A` is the result type. `MayMiss` is a type parameter describing whether the loader can return `LoadResult.NotFound`. Use `true` if it can, `false` if it cannot, and `Boolean` when unknown.

A fallback can miss only if both branches can miss. A constant fallback guarantees a value when the first key is absent. Scala can still widen the type of the fallback to `Boolean`, and a blueprint method can inherit the same broad type from the adapter’s `Loader[A]` alias. Both can keep `Missing` in the plan’s error type.

If you need the narrower error type, specify it on the method and on `orElse`. Suppose `deploymentPort` reads an integer in plain Scala. The three type arguments on `orElse` say the fallback returns an `Int`, has no errors (`Nothing`) and cannot miss (`false`).

```scala
def port: Loader[Resolved, FieldLoadError, Int, false] =
  deploymentPort.orElse[Int, Nothing, false](
    next = Loader.constant(label = "Default", value = 8080)
  )
```

A loader that promises `false` but returns `NotFound` breaks its contract. Decval raises an `InvalidLoadPlan` exception.

## Implementing a loader

A custom loader’s `run` method receives a `SourceReader` and an `Access[F]` instance. Read through `read(source, key)` and list every possible key in `dependencies`. An empty list promises no source I/O. An undeclared read raises `InvalidLoadPlan`.

Source identity matters. Share the same source object to share a captured state. Two objects with the same label are still independent.
