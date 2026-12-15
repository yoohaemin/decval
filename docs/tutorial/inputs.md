# 2. Supply four Scala values

<p class="learning-goal">We introduce cells, which let us load data that already has a Scala type.</p>

The modules in [step 1](./needs) group values by who uses them. Our suppliers group them differently. The aviation API provides both airports and restrictions, even though the map only needs the airports.

## Stand in for the suppliers

Append these samples to `FlightTracker.sc`. The API is a local Scala object so you can try the example without a network connection.

<<< @/public/FlightTracker.sc#aviation{scala}

A tiny image stands in for the weather service. One SVG stands in for the app’s collection of aircraft silhouettes.

<<< @/public/FlightTracker.sc#other{scala}

## Give a value a source

Decval’s `nativeModel.cell` method describes a named Scala value. A cell can supply the value directly, without converting it to text first.

We’ll write a helper called `supplied`. It takes a source label and a sample value. It returns a **loader**, an instruction Decval can run later.

<<< @/public/FlightTracker.sc#native{scala}

`Right(value)` tells Decval our sample read succeeds. `Resolved` selects plain Scala reads.

## Make the four loaders

First, give the airport directory its own loader. Later we’ll swap just this one.

<<< @/public/FlightTracker.sc#directory{scala}

Now do the same for the other three values. The labels will appear in the final report.

<<< @/public/FlightTracker.sc#rest{scala}

We now have four typed loaders. The fifth field, `serverPort`, arrives as text.
