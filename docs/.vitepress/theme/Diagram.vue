<!--
  This Source Code Form is subject to the terms of the Mozilla Public
  License, v. 2.0. If a copy of the MPL was not distributed with this
  file, You can obtain one at http://mozilla.org/MPL/2.0/.
-->

<script setup lang="ts">
import { computed, ref } from "vue";
const raw = ref("9090");
const n = computed(() => Number(raw.value));
const state = computed(() => {
  if (!raw.value) return "file";
  return /^[+-]?(?:\d+\.?\d*|\.\d+)(?:e[+-]?\d+)?$/i.test(raw.value) &&
    Number.isInteger(n.value) &&
    n.value >= 1 &&
    n.value <= 65535
    ? "env"
    : "error";
});
const presets = [
  ["Override", "9090"],
  ["Remove", ""],
  ["Invalid", "70000"],
];
</script>

<template>
  <section
    class="diagram"
    id="try"
    aria-label="Port resolution simulation"
    :data-state="state"
  >
    <header>
      <span><i /> Interactive example</span><code>server.port</code>
    </header>
    <div class="sources">
      <label class="node env"
        >Environment<small>SERVER_PORT</small>
        <input
          v-model="raw"
          placeholder="Unset"
          aria-label="SERVER_PORT override"
          autocomplete="off"
          spellcheck="false"
        />
      </label>
      <div class="node file">
        Default file<small>application.conf</small><strong>8080</strong>
      </div>
    </div>
    <svg viewBox="0 0 400 66" preserveAspectRatio="none" aria-hidden="true">
      <path class="env" d="M96 0 V12 Q96 32 116 32 H180 Q200 32 200 52 V66" />
      <path
        class="file"
        d="M304 0 V12 Q304 32 284 32 H220 Q200 32 200 52 V66"
      />
      <circle cx="200" cy="59" r="4" />
    </svg>
    <div class="result" role="status">
      <small>{{ state === "error" ? "Load rejected" : "Resolved port" }}</small>
      <strong>{{
        state === "error" ? "Invalid port" : state === "env" ? n : 8080
      }}</strong>
      <span>{{
        state === "error"
          ? "Use an integer from 1 to 65535"
          : "From " + (state === "env" ? "Environment" : "application.conf")
      }}</span>
    </div>
    <footer>
      <button
        v-for="[label, value] in presets"
        :key="label"
        :aria-pressed="raw === value"
        @click="raw = value"
      >
        {{ label }}
      </button>
    </footer>
  </section>
</template>
