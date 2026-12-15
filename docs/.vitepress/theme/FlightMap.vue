<!--
  This Source Code Form is subject to the terms of the Mozilla Public
  License, v. 2.0. If a copy of the MPL was not distributed with this
  file, You can obtain one at http://mozilla.org/MPL/2.0/.
-->

<script setup lang="ts">
import { computed, ref } from "vue";

const database = ref(false);
const selected = ref("Airport directory");
const modules = ["Map", "Flight Planner", "Web Server"];
const fields = [
  "Aircraft silhouettes",
  "Airport directory",
  "Weather radar",
  "Airspace restrictions",
  "Listening port",
];
const providers = [
  "Bundled assets",
  "Aviation API",
  "Weather service",
  "Database",
  "Environment",
];
const consumers = [[0], [0, 1], [0, 1], [1], [2]];
const suppliers = computed(() => [0, database.value ? 3 : 1, 2, 1, 4]);
const rows = [
  [0.5, 2.5, 4],
  [0, 1, 2, 3, 4],
  [0, 1, 2, 3, 4],
];
const visible = computed(() =>
  fields.map(
    (field, i) =>
      !selected.value ||
      field === selected.value ||
      consumers[i].some((m) => modules[m] === selected.value) ||
      providers[suppliers.value[i]] === selected.value,
  ),
);
function matches(col: number, n: number) {
  return visible.value.some(
    (show, i) =>
      show &&
      (col === 0
        ? consumers[i].includes(n)
        : col === 1
          ? n === i
          : suppliers.value[i] === n),
  );
}
function flow(from: number, to: number) {
  const y = 10 + 20 * from;
  const z = 10 + 20 * to;
  return `M100 ${y} C50 ${y} 50 ${z} 2 ${z}`;
}
const lines = computed(() => [
  consumers.flatMap((list, i) =>
    list.map((m) => {
      // Give each incoming arrow its own spot on the module.
      const row = rows[0][m];
      const inputs = consumers.flatMap((targets, index) =>
        targets.includes(m) ? [index] : [],
      );
      const offset = (inputs.indexOf(i) - (inputs.length - 1) / 2) * 0.2;
      return { field: i, path: flow(i, row + offset) };
    }),
  ),
  suppliers.value.map((s, i) => ({ field: i, path: flow(s, i) })),
]);
function toggle(name: string) {
  selected.value = selected.value === name ? "" : name;
}
</script>

<template>
  <figure
    class="flight"
    aria-label="Flight tracker modules, values and sources"
  >
    <div class="switches">
      <strong>Airport directory</strong>
      <div>
        <button
          v-for="(label, i) in ['Aviation API', 'Database']"
          :key="label"
          :aria-pressed="database === !!i"
          @click="
            database = !!i;
            selected = 'Airport directory';
          "
        >
          {{ label }}
        </button>
      </div>
    </div>
    <div class="network">
      <template v-for="(column, c) in [modules, fields, providers]" :key="c">
        <div class="column">
          <b>{{ ["Modules", "Values", "Sources"][c] }}</b>
          <div class="nodes">
            <template v-for="(name, n) in column" :key="name">
              <button
                v-if="c !== 2 || n !== 3 || database"
                :style="{ top: 10 + 20 * rows[c][n] + '%' }"
                :aria-pressed="selected === name"
                :class="{ muted: !matches(c, n) }"
                @click="toggle(name)"
              >
                {{ name }}
              </button>
            </template>
          </div>
        </div>
        <div v-if="c < 2" class="wires" aria-hidden="true">
          <svg viewBox="0 0 100 100" preserveAspectRatio="none">
            <defs>
              <marker
                :id="`flight-arrow-${c}`"
                markerUnits="userSpaceOnUse"
                markerWidth="14"
                markerHeight="3.2"
                refX="0"
                refY="1.6"
              >
                <polygon
                  points="0,1.6 14,0 14,3.2"
                  fill="var(--vp-c-brand-1)"
                />
              </marker>
            </defs>
            <path
              :marker-end="`url(#flight-arrow-${c})`"
              v-for="(line, i) in lines[c]"
              :key="i"
              :d="line.path"
              :class="{ muted: !visible[line.field] }"
            />
          </svg>
        </div>
      </template>
    </div>
    <div class="compact">
      <button
        v-for="(field, i) in fields"
        :key="field"
        :aria-pressed="selected === field"
        :class="{ muted: !visible[i] }"
        @click="toggle(field)"
      >
        <strong>{{ field }}</strong>
        <span
          >{{ providers[suppliers[i]] }} →
          {{ consumers[i].map((m) => modules[m]).join(" & ") }}</span
        >
      </button>
    </div>
    <figcaption aria-live="polite">
      {{
        database
          ? "The directory now comes from the database. Both modules still use it."
          : "The Aviation API supplies the airport directory to both the Map and the Flight Planner."
      }}
    </figcaption>
    <div class="actions">
      <span>Select a name to trace its connections.</span
      ><button @click="selected = ''" :disabled="!selected">Show all</button>
    </div>
  </figure>
</template>

<style scoped>
.flight {
  margin: 24px 0;
  padding: 20px;
  background: var(--vp-c-bg-soft);
  border: 1px solid var(--vp-c-divider);
  border-radius: 16px;
  font-size: 14px;
  line-height: 1.45;
  container-type: inline-size;
}
.switches,
.actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.switches > div {
  display: flex;
  gap: 3px;
  background: var(--vp-c-bg);
  padding: 4px;
  border-radius: 10px;
}
button {
  font: inherit;
  font-weight: 650;
  cursor: pointer;
  color: var(--vp-c-brand-1);
  border-radius: 7px;
  padding: 7px 12px;
}
button:hover,
button:focus-visible {
  outline: 2px solid var(--vp-c-brand-1);
}
button[aria-pressed="true"] {
  background: var(--vp-c-brand-1);
  color: var(--vp-c-bg);
}
.network {
  display: grid;
  grid-template-columns: 24% 11% 30% 11% 24%;
  text-align: center;
  margin: 22px 0 12px;
}
.column b {
  display: block;
  height: 26px;
  text-transform: uppercase;
  letter-spacing: 0.08em;
  font: 600 12px var(--vp-font-family-mono);
  color: var(--vp-c-text-2);
}
.nodes,
.wires {
  position: relative;
  height: 310px;
}
.nodes button {
  position: absolute;
  width: 100%;
  left: 0;
  transform: translateY(-50%);
  min-height: 42px;
  border: 1px solid var(--vp-c-divider);
  padding: 6px 3px;
}
.nodes button[aria-pressed="false"] {
  background: var(--vp-c-bg);
  color: var(--vp-c-text-1);
}
.column:nth-child(3) button[aria-pressed="false"] {
  background: var(--vp-c-brand-soft);
  color: var(--vp-c-brand-1);
}
.wires {
  margin-top: 26px;
}
svg {
  width: 100%;
  height: 100%;
}
path {
  fill: none;
  stroke: var(--vp-c-brand-1);
  stroke-width: 1.7;
  vector-effect: non-scaling-stroke;
}
.muted {
  opacity: 0.45;
}
path.muted {
  opacity: 0.12;
}
.actions,
figcaption {
  font-size: 14px;
}
.actions {
  margin-top: 8px;
  color: var(--vp-c-text-2);
}
.actions button {
  padding: 3px 0;
}
button:disabled {
  opacity: 0.55;
  cursor: default;
  outline: none;
}
.compact {
  display: none;
}
@container (max-width:530px) {
  .network {
    display: none;
  }
  .compact {
    display: block;
    margin: 18px 0;
  }
  .compact button {
    width: 100%;
    text-align: left;
    color: var(--vp-c-text-1);
    font-weight: 400;
    display: grid;
    gap: 4px;
    padding: 10px 8px;
    border-top: 1px solid var(--vp-c-divider);
  }
  .compact button[aria-pressed="true"] {
    background: var(--vp-c-brand-soft);
  }
  .compact span {
    color: var(--vp-c-brand-1);
  }
  .switches button {
    padding: 6px 8px;
  }
}
</style>
