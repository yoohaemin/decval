<!--
  This Source Code Form is subject to the terms of the Mozilla Public
  License, v. 2.0. If a copy of the MPL was not distributed with this
  file, You can obtain one at http://mozilla.org/MPL/2.0/.
-->

<script setup lang="ts">
import { withBase } from "vitepress";

const link = (name: string) => withBase("/concepts/" + name + ".html");
</script>

<template>
  <figure
    class="concept-map"
    aria-label="How Decval connects external data to application values"
  >
    <div class="branches">
      <div class="branch domain">
        <div class="side">Application domain</div>
        <a :href="link('shape')" aria-describedby="q-shape"
          >Shape
          <small class="trait"
            >trait ServerSettings[F[+_]] {<br />&nbsp;&nbsp;def port: F[Int]<br />}</small
          ><span class="question" id="q-shape" role="tooltip"
            >What does the application need?</span
          ></a
        >
        <span class="arrow"><span>declares</span></span>
        <div class="field">Field<small>def port: F[Int]</small></div>
      </div>
      <div class="branch input">
        <div class="side">External world</div>
        <a :href="link('model')" aria-describedby="q-model"
          >Model<small>flatModel<br />jsonModel<br />nativeModel</small
          ><span class="question" id="q-model" role="tooltip"
            >What kind of data do we have?</span
          ></a
        >
        <span class="arrow">defines types for</span>
        <div class="pair">
          <a :href="link('source')" aria-describedby="q-source"
            >Source<small>file<br />http<br />db</small
            ><span class="question" id="q-source" role="tooltip"
              >Where do we get the data?</span
            ></a
          >
          <span aria-hidden="true">+</span>
          <a :href="link('decoder')" aria-describedby="q-decoder"
            >Decoder<small>int<br />string<br />boolean</small
            ><span class="question" id="q-decoder" role="tooltip"
              >How do we interpret a raw value?</span
            ></a
          >
        </div>
        <span class="arrow">pair a location with a decoder</span>
        <a :href="link('loader')" aria-describedby="q-loader"
          >Loader<small>readPort</small
          ><span class="question" id="q-loader" role="tooltip"
            >How do we get one field?</span
          ></a
        >
      </div>
    </div>
    <div class="join" aria-hidden="true"></div>
    <a class="bridge" :href="link('blueprint')" aria-describedby="q-blueprint"
      >Blueprint<small>def port: Loader[Int] = readPort</small
      ><span class="question" id="q-blueprint" role="tooltip"
        >Which instruction goes with each field?</span
      ></a
    >
    <span class="arrow">LoadPlan.of builds</span>
    <a class="plan" :href="link('plan')" aria-describedby="q-plan"
      >Plan<span class="question" id="q-plan" role="tooltip"
        >How do we run it?</span
      ></a
    >
    <span class="arrow">direct() uses</span>
    <a class="plan" :href="link('access')" aria-describedby="q-access"
      >Access<small>DirectAccess · ZQueryAccess</small>
      <span class="question" id="q-access" role="tooltip"
        >How should the application run its reads?</span
      >
    </a>
    <span class="arrow">on success</span>
    <div class="result-node">
      Resolved values<small>def port: Int = 8080</small>
    </div>
  </figure>
</template>

<style scoped>
.concept-map {
  --line: var(--vp-c-brand-1);
  margin: 16px 0;
  padding: 22px 16px 16px;
  border: 1px solid var(--vp-c-divider);
  border-radius: 16px;
  background: var(--vp-c-bg-soft);
  text-align: center;
  container-type: inline-size;
  color: var(--vp-c-text-1);
  font-size: 15px;
  line-height: 1.4;
}
.branches,
.pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.branch {
  display: flex;
  flex-direction: column;
}
.side {
  font-size: 12px;
  font-weight: 800;
  text-transform: uppercase;
  letter-spacing: 0.07em;
  margin-bottom: 12px;
}
.concept-map a,
.field,
.result-node {
  display: block;
  background: var(--vp-c-bg);
  border: 1px solid var(--vp-c-divider);
  border-radius: 9px;
  padding: 10px 4px;
  font-weight: 750;
  text-decoration: none;
  overflow-wrap: anywhere;
}
.concept-map a:hover,
.concept-map a:focus-visible {
  border-color: var(--line);
  text-decoration: underline;
}
small {
  display: block;
  font: 13px/1.6 var(--vp-font-family-mono);
  color: var(--vp-c-text-2);
  margin-top: 3px;
}
.trait {
  white-space: pre;
  text-align: left;
  width: fit-content;
  margin-inline: auto;
}
.pair {
  grid-template-columns: 1fr auto 1fr;
  gap: 5px;
  align-items: center;
}
.arrow {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  font-size: 12px;
  color: var(--vp-c-text-2);
}
.arrow::before {
  content: "";
  height: 10px;
  border-left: 1px solid var(--line);
}
.arrow::after,
.join::after {
  content: "";
  display: block;
  border: 5px solid transparent;
  border-top: 7px solid var(--line);
  border-bottom: 0;
}
.domain .arrow {
  flex: 1;
  background: linear-gradient(var(--line), var(--line)) center bottom / 1px 100%
    no-repeat;
}
.domain .arrow::before {
  display: none;
}
.domain .arrow::after {
  position: absolute;
  bottom: 0;
}
.domain .arrow {
  position: relative;
}
.domain .arrow span {
  background: var(--vp-c-bg-soft);
  padding: 4px;
}
.join {
  position: relative;
  width: calc(50% + 8px);
  height: 15px;
  border: solid var(--line);
  border-width: 0 1px 1px;
  margin: 0 auto 18px;
  border-radius: 0 0 8px 8px;
}
.join::before,
.join::after {
  position: absolute;
  left: 50%;
  transform: translateX(-50%);
}
.join::before {
  content: "";
  top: 100%;
  height: 13px;
  border-left: 1px solid var(--line);
}
.join::after {
  top: calc(100% + 12px);
}
.concept-map .bridge,
.plan,
.result-node {
  width: min(100%, 310px);
  margin: auto;
}
.concept-map .bridge {
  background: var(--vp-c-brand-soft);
  border-color: var(--line);
}
.result-node {
  background: #103b35;
  color: white;
}
.result-node small {
  color: #abf4dd;
}
.concept-map a {
  position: relative;
}
.question {
  display: none;
  position: absolute;
  z-index: 2;
  bottom: calc(100% + 5px);
  left: 50%;
  transform: translateX(-50%);
  width: max-content;
  max-width: min(240px, 85cqw);
  padding: 9px 12px;
  border-radius: 8px;
  background: var(--vp-c-text-1);
  color: var(--vp-c-bg);
  font-size: 13px;
  font-weight: 600;
  box-shadow: 0 4px 14px #0002;
}
.concept-map a:is(:hover, :focus-visible) .question {
  display: block;
}
.pair a:first-child .question {
  left: 0;
  transform: none;
}
.pair a:last-child .question {
  left: auto;
  right: 0;
  transform: none;
}
@media (hover: none) {
  .concept-map a .question {
    display: block;
    position: static;
    transform: none;
    width: auto;
    padding: 5px 0 0;
    margin: auto;
    background: none;
    box-shadow: none;
    color: var(--vp-c-text-2);
    font-weight: 500;
  }
}
@container (max-width: 510px) {
  .trait {
    font-size: 11px;
  }
}
@container (max-width: 430px) {
  .branches {
    grid-template-columns: 1fr;
    gap: 10px;
  }
  .domain .arrow {
    background: none;
    position: static;
  }
  .domain .arrow::before {
    display: block;
  }
  .domain .arrow::after {
    position: static;
  }
  .domain .arrow span {
    padding: 0;
  }
  .input::before {
    content: "+";
    font-size: 22px;
    margin-bottom: 8px;
    color: var(--line);
  }
  .join {
    border: 0;
    margin-bottom: 4px;
  }
  .join::before {
    top: 0;
  }
  .join::after {
    top: 12px;
  }
  .side {
    margin-bottom: 6px;
  }
  .branch {
    font-size: 14px;
  }
}
@media (max-width: 520px) {
  .concept-map {
    padding-inline: 8px;
    margin-inline: -8px;
  }
}
</style>
