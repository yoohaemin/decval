# 1. Declare the modules

<p class="learning-goal">We introduce shapes by asking what each part of a flight tracker needs.</p>

The map draws aircraft over a radar image. The planner checks for restricted airspace. Both need the same airports and weather. The web server needs just a port.

Try switching the airport directory to **Database**. Which modules need to change?

<FlightMap />

## Start a script

Create `FlightTracker.sc` and append the examples from all five chapters in order. You’ll need [Scala CLI](https://scala-cli.virtuslab.org/) and JDK 21. The script uses Decval Core.

<<< @/public/FlightTracker.sc#setup{scala}

The data below is small enough to keep in memory. These four case classes stand in for the types a flight tracker would use.

<<< @/public/FlightTracker.sc#types{scala}

## Give each module a shape

A **shape** is a trait you write. The type parameter `F` lets you describe both loading instructions and the values they produce.

The map looks up airports by code and aircraft icons by type.

<<< @/public/FlightTracker.sc#map{scala}

The planner shares two fields with the map. Its third field tells it which zones to avoid.

<<< @/public/FlightTracker.sc#planner{scala}

Only the web server needs a configuration setting.

<<< @/public/FlightTracker.sc#server{scala}

## Bring the shapes together

Ordinary Scala inheritance combines the three traits. The matching declarations of `airports` and `weatherRadar` each become one field.

<<< @/public/FlightTracker.sc#tracker{scala}

Count the distinct names. There are five. We haven’t chosen a single source yet.

<script setup>
import FlightMap from '../.vitepress/theme/FlightMap.vue'
</script>
