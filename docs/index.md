---
layout: page
sidebar: false
aside: false
title: Introduction
---

<main class="intro">
<div class="lead">
<div class="pitch">
<div class="eyebrow">DECVAL &nbsp; / &nbsp; SCALA 3</div>

# Declarative values <br>for <em>Scala.</em>

Let each module declare the values it needs. Choose where those values come from in one place.

<div class="links"><a :href="withBase('/getting-started.html')">Get started <span>→</span></a><a href="#what-is-decval">Explore the idea ↓</a></div>

</div>
<Diagram/>
</div>

<nav class="paths" aria-label="Explore the documentation">
<a :href="withBase('/overview.html')"><b>Overview →</b>See how Decval works</a>
<a :href="withBase('/getting-started.html')"><b>Getting started →</b>Load one value</a>
<a :href="withBase('/tutorial/')"><b>Tutorial →</b>Build a flight tracker</a>
<a :href="withBase('/cookbook/')"><b>Cookbook →</b>Follow a recipe</a>
<a :href="withBase('/reference/')"><b>Reference →</b>Look up an API</a>
</nav>

<div class="reading vp-doc">

## What is Decval?

Decval is a Scala library for declaring the values your application needs and describing how to obtain them.

## Why Decval?

Applications are organized around what they do. Data sources are organized around what they provide.

A single module may need values from several sources. A single source may supply values to several modules. And different modules may need the same value.

As an application grows, keeping track of these relationships becomes increasingly difficult.

Decval lets you describe these two sides independently and connect them in one place. Each module declares what it needs, without knowing where its values come from or how they are obtained.

## Why should I care?

Think about what happens when you need to do any of the following.

- Move a setting from an environment variable to a database.
- Replace an external data provider.
- Introduce a new module that needs values already used elsewhere.
- Refresh a value periodically without restarting the application.
- Find out where a particular value came from.
- Validate all the values your application depends on before accepting traffic.

How much of your application would you have to change?

With Decval, you can address these concerns independently of the modules that consume the values. Your application continues to ask for the same Scala types, regardless of how those values are obtained.

If you know Decrel, think of a flight tracker. Decrel can describe how to find the departure airport for a particular flight. Decval can describe how to load the airport directory shared by all flights. The directory can change over time and still be shared.

[**See the overview →**](/overview) · [Build a flight tracker](/tutorial/)

</div>
</main>

<script setup>
import { withBase } from 'vitepress'
</script>
