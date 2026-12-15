# Cookbook

Every recipe starts from scratch. Add the [module](../reference/modules) named on the page and put the Scala blocks in order in a Scala CLI script unless the recipe specifies a file. For a guided project, [build a flight tracker](../tutorial/).

## Reading data

Start with a document, two different sources or a Scala value you already have.

- [Read HOCON](./hocon)
- [Read a JSON document](./json)
- [Decode a case class](./product)
- [Combine text and JSON](./mixed)
- [Build one value from two sources](./combine)
- [Load an existing Scala value](./native)

## Loading efficiently

Three fields can share one request. Pick your batching library to see the same example in your stack.

- [Batch reads with ZQuery](./zquery)
- [Batch reads with Fetch](./fetch)
- [Load only one module](./partial)

## Working with effects

Run a plan in your application and give each service just the values it needs.

- [Read settings with ZIO](./zio)
- [Load with Cats Effect](./cats)
- [Provide views to ZIO services](./services)

## Designing models

Choose how raw data is represented and how your application interprets it.

- [Assemble a device model](./device)
- [Store JSON numbers as doubles](./double-json)
- [Define a new raw value](./coordinates)
- [Share a decoder across models](./shared)
- [Read a custom text format](./text)

## Handling failures

Decide what to accept and what to report when something goes wrong.

- [Distinguish absence from bad input](./optional)
- [Collect multiple errors](./errors)
- [Validate related fields](./related)
- [Inspect values safely](./redaction)

## Working with changing values

Keep good data available while the next update is checked.

- [Refresh a live value](./refresh)
- [Keep related values consistent](./consistent)
- [Manage overrides](./overrides)
- [Validate a proposed change](./edits)

## Development and tooling

Check the application and its inputs before deployment.

- [Build several plans from one blueprint type](./factory)
- [Substitute a source in a test](./testing)
