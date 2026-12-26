import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import * as THREE from "three";
import { islands, occlusion, PARTS, windowsOf } from "../src/bake.ts";
import { Falling } from "../src/falling.ts";
import { readModels } from "../src/models.ts";
import { PRESETS, SHADOWS_M, TOGGLES } from "../src/options.ts";
import { Pacer } from "../src/pacer.ts";
import { makePlants } from "../src/plants.ts";
import { Quality } from "../src/quality.ts";
import { Sky } from "../src/sky.ts";
import { newAir } from "../src/air.ts";
import type { ThemeName } from "../src/messages.ts";
import { THEMES } from "../src/themes.ts";

/** The times of the pictures that are drawn in `seconds` of a display with `hz`. `late` is how much a call may come too late. */
function pictures(hz: number, seconds: number, late: number, isCapped = true) {
  const pacer = new Pacer();
  pacer.isCapped = isCapped;
  const drawn: number[] = [];
  for (let i = 0; i < hz * seconds; i++) {
    const at = 1000 + (i * 1000) / hz + late * Math.abs(Math.sin(i * 12.9898));
    if (pacer.isDue(at)) drawn.push(at);
  }
  return { drawn, pacer };
}

// VIEW-14
test("a 60 Hz display shows every picture, however late the timer is", () => {
  for (const hz of [59.8, 60, 60.3]) for (const late of [0, 3, 8, 14]) assert.equal(pictures(hz, 60, late).drawn.length, Math.ceil(hz * 60), `${hz} Hz, ${late} ms`);
});

test("a 120 Hz display shows every second picture, evenly", () => {
  for (const late of [0, 0.5, 2]) {
    const { drawn, pacer } = pictures(120, 60, late);
    const settled = drawn.filter((at) => at > 2000);
    assert.ok(Math.abs(settled.length / 59 - 60) < 0.2, `${settled.length / 59} fps`);
    for (let i = 1; i < settled.length; i++) assert.ok(Math.abs(settled[i]! - settled[i - 1]! - 16.7) < 1 + 2 * late);
    assert.ok(Math.abs(pacer.aimMs - 16.7) < 0.5 + late);
  }
  assert.equal(pictures(120, 10, 0, false).drawn.length, 1200, "without the cap");
});

test("other displays never get more than 60 pictures, and their pace is not taken for slowness", () => {
  for (const hz of [90, 144]) {
    const { drawn, pacer } = pictures(hz, 60, 0);
    assert.ok(drawn.length / 60 < 61 && drawn.length / 60 > 44, `${hz} Hz: ${drawn.length / 60}`);
    const quality = new Quality();
    for (let i = 1; i < drawn.length; i++) quality.tell(drawn[i]! - drawn[i - 1]!, pacer.aimMs);
    assert.equal(quality.level, 0);
  }
});

test("a picture that takes too long at 120 Hz is followed by the next one at once", () => {
  const pacer = new Pacer();
  let now = 0;
  let count = 0;
  while (now < 20_000) {
    // Each picture misses one refresh.
    now += pacer.isDue(now) ? (count++, 1000 / 60) : 1000 / 120;
  }
  assert.ok(count > 59 * 20, `${count / 20} fps`);
});

// VIEW-14: the table in docs/architecture.md section 10
test("fog ends before the last thing that is drawn, in all weather and both presets", () => {
  for (const preset of Object.values(PRESETS)) {
    const scene = new THREE.Scene();
    const sky = new Sky(scene, new THREE.Texture(), newAir());
    sky.setPreset(preset);
    for (const theme of Object.keys(THEMES) as ThemeName[]) {
      for (const time of THEMES[theme].times) for (const weather of THEMES[theme].weathers) {
        sky.set(theme, time, weather);
        assert.ok((scene.fog as THREE.Fog).far <= preset.viewM * 0.96, `${theme} ${weather}`);
      }
    }
    assert.equal(sky.sunLight.castShadow, preset.shadowMap > 0);
  }
  const falling = new Falling();
  falling.set("rain", new THREE.Color(), false);
  for (const [name, count] of [["low", 325], ["high", 1300]] as const) {
    falling.thin(0, PRESETS[name].falling);
    assert.equal(falling.count, count);
  }
  assert.equal(new Set(TOGGLES).size, 8);
});

test("shadows move over the land only in whole steps", () => {
  const sky = new Sky(new THREE.Scene(), new THREE.Texture(), newAir());
  sky.setPreset(PRESETS.high);
  sky.set("mountain", "midday", "clear");
  const step = SHADOWS_M / PRESETS.high.shadowMap;
  const right = new THREE.Vector3(sky.toLight.z, 0, -sky.toLight.x).normalize();
  const above = new THREE.Vector3().crossVectors(sky.toLight, right);
  for (let i = 0; i < 200; i++) {
    const [x, y, z] = [i * 0.137, 600 + i * 0.011, -9000 - i * 0.19];
    sky.update(1 / 60, i * 0.001, x, y, z);
    const at = sky.sunLight.target.position.clone().add(new THREE.Vector3(x, y, z));
    for (const axis of [right, above]) {
      const steps = at.dot(axis) / step;
      assert.ok(Math.abs(steps - Math.round(steps)) < 1e-3, `${steps}`);
    }
  }
});

const models = readModels(new Uint8Array(readFileSync(new URL("../models/models.glb", import.meta.url))).buffer);

test("a pane of glass has one number, and walls have whole windows", () => {
  for (const [name, shape] of models) {
    const extra = shape.getAttribute("extra") as THREE.BufferAttribute;
    const index = shape.getIndex()!;
    let panes = 0;
    for (let i = 0; i < index.count; i += 3) {
      const corners = [0, 1, 2].map((k) => index.getX(i + k));
      const [glow, number] = [corners.map((c) => extra.getX(c)), corners.map((c) => extra.getY(c))];
      if (glow.some((value) => value > 0.9)) {
        panes++;
        assert.ok(glow.every((value) => value > 0.9) && new Set(number).size === 1, name);
      }
    }
    if (/^tower/.test(name)) assert.ok(panes > 0, name);
  }
  // A wall of 7 by 10 m: 3 columns and 3 rows, and the numbers at its corners are whole.
  const wall = [0, 0, 0, 7, 0, 0, 0, 10, 0, 7, 0, 0, 7, 10, 0, 0, 10, 0];
  const windows = windowsOf(wall, () => true);
  assert.deepEqual([...windows], [0, 0, 3, 0, 0, 3, 3, 0, 3, 3, 0, 3]);
  const tower = makePlants().neonTower.getAttribute("extra");
  for (let i = 0; i < tower.count; i++) {
    if (Math.abs(tower.getX(i) - 0.5) > 0.01) continue;
    for (const value of [tower.getY(i), tower.getW(i)]) assert.ok(Math.abs(((value * 255) / PARTS) % 1) < 1e-6);
  }
});

test("a corner is darker than an open wall, and separate triangles are separate islands", () => {
  // A floor, and a wall at its edge.
  const floor = [0, 0, 0, 4, 0, 4, 4, 0, 0, 0, 0, 0, 0, 0, 4, 4, 0, 4];
  const wall = [0, 0, 0, 4, 0, 0, 0, 4, 0, 4, 0, 0, 4, 4, 0, 0, 4, 0];
  const up = floor.map((_, i) => (i % 3 === 1 ? 1 : 0));
  const open = occlusion(floor, up, 2, 64);
  assert.ok(Math.max(...open) < 0.01);
  const both = occlusion([...floor, ...wall], [...up, ...wall.map((_, i) => (i % 3 === 2 ? 1 : 0))], 2, 64);
  assert.ok(both[0]! > 0.15 && both[1]! < 0.02, `${both[0]} and ${both[1]}`);
  assert.deepEqual([...islands([...floor, ...floor.map((value) => value + 50)], () => true)], [0, 0, 1, 1]);
});
