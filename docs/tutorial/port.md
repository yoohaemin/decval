# 3. Read the server port

<p class="learning-goal">We introduce fallback by giving the deployment a chance to override a default.</p>

The web server normally listens on `8080`. A deployment can set `SERVER_PORT`. If someone types `eight`, we want to catch the mistake.

## Read the environment

Unlike the samples in [step 2](./inputs), this source reads your real environment. We use the environment variable’s exact name, `SERVER_PORT`, as the key.

<<< @/public/FlightTracker.sc#env{scala}

`keys` is a `Vector[String]` of names Decval wants to look up. Here it contains just `SERVER_PORT`. Our `lookup` function returns the whole environment map because Scala already has it in memory. Decval picks out the requested entry.

## Check the number

Decval supplies `flatModel.int` to read an integer. Its `emap` method lets us add our own rule for the port range.

<<< @/public/FlightTracker.sc#port{scala}

## Use a default only when missing

The first loader reads the environment. Decval’s `Loader.constant` method makes a second loader that always supplies the same number. The `orElse` method uses it only when the environment has no port.

<<< @/public/FlightTracker.sc#fallback{scala}

| `SERVER_PORT` | Outcome |
| --- | --- |
| Unset | Use `8080` |
| `9090` | Use `9090` |
| `eight` | Integer conversion fails before the range check |
| `80800` | Integer conversion succeeds, then the range check fails |

The second choice can also be another source. For example, once you [parse a HOCON document](../cookbook/hocon), you can pass its port loader to `orElse` in place of `Loader.constant(...)`. A missing key triggers fallback. [A failed read or invalid port stops the load](../reference/errors#fallback-and-optional-values).

If a rule depends on two fields, [check them together on the plan](../reference/plans#check-related-values).

That’s all five loaders. Next we’ll match each one to a field.
