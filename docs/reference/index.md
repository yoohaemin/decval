# Reference

Use these pages to look up a name or check a guarantee. See the [overview](../overview) for how the concepts fit together and the [cookbook](/cookbook/) for worked examples.

## Find a topic

| Question | Look here |
| --- | --- |
| Which dependency do I need? | [Modules and installation](./modules) |
| Which model fits my input? | [Models](./models) |
| What can I declare in a trait? | [Shapes and plans](./plans) |
| How does text become a typed value? | [Sources and decoders](./sources) |
| When does fallback run? | [Loaders and errors](./errors) |
| What stays consistent during a refresh? | [Views and caches](./views) |
| What does an operator write change? | [Storage and management](./storage) |

## Names in Scala

Some names describe a role in your code. Others are names you can import from `decval`. Here’s how to recognize each one.

| Term | What to look for in code |
| --- | --- |
| [Shape](./plans#shape) | A trait you define, such as `ServerSettings[F[+_]]`. |
| [Field](./plans#shape) | A member of your shape, such as `def port: F[Int]`. |
| [Blueprint](./plans#blueprint) | An instance of your trait whose fields return loaders. |
| [Model](./models) | An instance of `ValueModel`, such as `flatModel`. |
| [Source](./sources#locations) | An object that supplies data for requested keys. Each model defines a `Source` class. |
| [Location](./sources#locations) | The object returned when you select a key on a source. |
| [Decoder](./sources#decoding) | An instance of the model’s `Decoder[A]` class, such as `flatModel.int`. |
| [Loader](./errors) | An instance of the `Loader` trait describing one read. |
| [Fallback](./errors#fallback-and-optional-values) | A rule expressed by calling the `orElse` method on a loader. |
| [Plan](./plans#plan-operations) | An instance of the `LoadPlan` class. `LoadPlan.of` is the macro that generates its construction code. |
| [Resolved](./plans#shape) | A type alias. `Resolved[A]` means `A`. |
| [Successful load](./plans#plan-operations) | A `Loaded[A]` case class instance containing the value and its origins. |
| [Provenance](./sources#inspection) | Information about those origins, recorded in `loaded.resolutions`. |
| [Access](../concepts/access) | The `Access[F]` trait describes how Decval combines reads in `F`. |
| [View](./views) | An instance of the `View` trait that a consumer can ask for a fresh read. |
| [Cell](./models#when-you-already-have-a-scala-value) | An instance of `nativeModel.Cell[A]` describing a single named Scala value. |
| [Live cache](./views#live-refresh) | An object implementing `LiveCache` that holds data between refreshes. |
| [Store](./storage) | An object implementing a model’s `VersionedStore` trait. |
| [Manager](./storage#storedsource-and-storemanager) | An instance of a model’s `StoreManager` class that checks edits against field declarations. |
