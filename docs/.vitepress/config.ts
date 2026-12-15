/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

import { defineConfig } from "vitepress";

const concepts = [
  ["Model", "model"],
  ["Source", "source"],
  ["Decoder", "decoder"],
  ["Shape", "shape"],
  ["Loader", "loader"],
  ["Blueprint", "blueprint"],
  ["Plan", "plan"],
  ["Access", "access"],
];
const tracker = [
  ["1. Declare the modules", "needs"],
  ["2. Supply four Scala values", "inputs"],
  ["3. Read the server port", "port"],
  ["4. Wire the blueprint", "blueprint"],
  ["5. Run the tracker", "run"],
];
const recipes = [
  {
    text: "Reading data",
    pages: [
      ["Read HOCON", "hocon"],
      ["Read a JSON document", "json"],
      ["Decode a case class", "product"],
      ["Combine text and JSON", "mixed"],
      ["Build one value from two sources", "combine"],
      ["Load an existing Scala value", "native"],
    ],
  },
  {
    text: "Loading efficiently",
    pages: [
      ["Batch reads with ZQuery", "zquery"],
      ["Batch reads with Fetch", "fetch"],
      ["Load only one module", "partial"],
    ],
  },
  {
    text: "Working with effects",
    pages: [
      ["Read settings with ZIO", "zio"],
      ["Load with Cats Effect", "cats"],
      ["Provide views to ZIO services", "services"],
    ],
  },
  {
    text: "Designing models",
    pages: [
      ["Assemble a device model", "device"],
      ["Store JSON numbers as doubles", "double-json"],
      ["Define a new raw value", "coordinates"],
      ["Share a decoder across models", "shared"],
      ["Read a custom text format", "text"],
    ],
  },
  {
    text: "Handling failures",
    pages: [
      ["Distinguish absence from bad input", "optional"],
      ["Collect multiple errors", "errors"],
      ["Validate related fields", "related"],
      ["Inspect values safely", "redaction"],
    ],
  },
  {
    text: "Working with changing values",
    pages: [
      ["Refresh a live value", "refresh"],
      ["Keep related values consistent", "consistent"],
      ["Manage overrides", "overrides"],
      ["Validate a proposed change", "edits"],
    ],
  },
  {
    text: "Development and tooling",
    pages: [
      ["Build several plans from one blueprint type", "factory"],
      ["Substitute a source in a test", "testing"],
    ],
  },
];
const reference = [
  ["Names in Scala", "#names-in-scala"],
  ["Modules and installation", "modules"],
  ["Models", "models"],
  ["Shapes and plans", "plans"],
  ["Sources and decoders", "sources"],
  ["Loaders and errors", "errors"],
  ["Views and caches", "views"],
  ["Storage and management", "storage"],
];
function group(text: string, path: string, pages: string[][]) {
  return {
    text,
    items: pages.map(([text, slug]) => ({
      text,
      link: "/" + path + "/" + slug,
    })),
  };
}
export default defineConfig({
  title: "decval",
  base: process.env.DOCS_BASE || "/",
  description: "Declarative value resolution for Scala",
  head: [
    [
      "link",
      { rel: "icon", href: (process.env.DOCS_BASE || "/") + "mark.svg" },
    ],
  ],
  themeConfig: {
    logo: "/mark.svg",
    nav: [
      { text: "Overview", link: "/overview" },
      { text: "Getting started", link: "/getting-started" },
      { text: "Tutorial", link: "/tutorial/" },
      { text: "Cookbook", link: "/cookbook/" },
      { text: "Reference", link: "/reference/" },
    ],
    sidebar: [
      {
        text: "Learn",
        items: [
          { text: "Introduction", link: "/" },
          { text: "Overview", link: "/overview" },
          { text: "Getting started", link: "/getting-started" },
        ],
      },
      group("Concepts", "concepts", concepts),
      { ...group("Tutorial", "tutorial", tracker), link: "/tutorial/" },
      {
        text: "Cookbook",
        link: "/cookbook/",
        items: recipes.map(({ text, pages }) => ({
          ...group(text, "cookbook", pages),
          collapsed: true,
        })),
      },
      { ...group("Reference", "reference", reference), link: "/reference/" },
    ],
    search: { provider: "local" },
    socialLinks: [
      {
        icon: "github",
        link: "https://github.com/yoohaemin/decval",
      },
    ],
    outline: 2,
  },
});
