# 4. Wire the blueprint

<p class="learning-goal">We introduce the blueprint that connects each field to its loader.</p>

We want to try two airport directories without rewriting the map or planner. Our `trackerPlan` function takes the airport loader as an argument so we can change that choice in one place.

## Implement all five fields

A **blueprint** is an instance of the shape whose methods return loaders. Here `DirectAccess.Loader` is Decval’s loader type alias for plain Scala.

Inside the function, each method assigns one of the loaders from [step 2](./inputs) or [step 3](./port) to a field. The `LoadPlan.of` macro builds a reusable plan from that implementation.

<<< @/public/FlightTracker.sc#blueprint{scala}

Notice that `airports` appears once. Both the map and the planner will get the same directory from a successful load.

## Choose the aviation API

Pass in the airport loader we built from the sample API. The plan’s `directDetailed()` method runs all five instructions and keeps the field name for each failed loader.

<<< @/public/FlightTracker.sc#first{scala}

`result` is a Scala `Either`. A `Right` holds the settings and a record of their sources. A `Left` holds the problems Decval found. In the final step we’ll use both outcomes.
