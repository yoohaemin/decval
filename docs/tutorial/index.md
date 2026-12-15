# Build a flight tracker

The map and the flight planner both need an airport directory. How can we change where it comes from without editing either module?

In five short steps, you’ll load all five fields of a `FlightTracker` and switch one source. Each step adds to the same Scala script.

1. [Declare the modules](./needs) — see who needs what.
2. [Supply four Scala values](./inputs) — connect the aviation data, radar and artwork.
3. [Read the server port](./port) — decode text and handle a missing setting.
4. [Wire the blueprint](./blueprint) — assign one loader per field.
5. [Run the tracker](./run) — inspect the results and switch the airport directory.

The examples use local data for the external services. You’ll need Scala CLI and JDK 21 to run the finished script.
