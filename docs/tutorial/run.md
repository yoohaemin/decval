# 5. Run the tracker

<p class="learning-goal">We introduce source inspection to check what changed when we switched providers.</p>

Continue from [step 4](./blueprint), or <a :href="withBase('/FlightTracker.sc')" download>download the complete FlightTracker.sc</a>. Both paths use the same code.

## Give each module its own settings

The three methods below stand in for the modules. Each takes just its own trait. With `Resolved`, the fields return ordinary Scala values.

<<< @/public/FlightTracker.sc#consumers{scala}

## Print the result

A successful load gives us one `FlightTracker[Resolved]`. Because it extends all three traits, we can pass it to each method. A failed load prints a summary instead.

<<< @/public/FlightTracker.sc#report{scala}

## Switch the airport directory

We’ll simulate a database with a local copy of the directory. Only the loader passed to `trackerPlan` changes. The map and planner keep their original code.

<<< @/public/FlightTracker.sc#switch{scala}

## Check where each field came from

Decval’s `Inspection.safe` method prepares field records for display. Here we print just the names and source labels from the second load.

<<< @/public/FlightTracker.sc#trace{scala}

## Try it

Run the finished script with a port override.

```sh
SERVER_PORT=9090 scala-cli run FlightTracker.sc
```

The first three lines come from the modules. The remaining five show the sources after the switch.

```text
Map: Haneda, 1 icon(s), 4 radar pixels
Planner: 1 restricted zone(s)
Server: port 9090
airports from Database
restrictions from Aviation API
serverPort from Environment
silhouettes from Bundled assets
weatherRadar from Weather service
```

Try changing the label from `"Database"` to `"Local copy"`. The report changes even though the airports stay the same. [Learn which values are safe to display](../reference/sources#inspection).

The airport directory moved to the database. Restrictions still come from the aviation API. Neither module needed to know about the change.

Run it again with `SERVER_PORT=eight`. You should see `LoadErrors(serverPort: decode failure at Environment[SERVER_PORT] (expected number, text is not a valid number))`. With the variable unset, the server uses `8080`.

[Explore the independent recipes →](../cookbook/)

<script setup>
import { withBase } from 'vitepress'
</script>
