import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import * as THREE from "three";
import { Clock, type Step } from "../preview/clock.ts";
import { makeRoute } from "../preview/generator.ts";
import { Chunk, makeShapes } from "../src/chunk.ts";
import { Falling } from "../src/falling.ts";
import { groundAt, headlandAt, landHeight, phaseOf, shoreAt } from "../src/land.ts";
import type { ThemeName } from "../src/messages.ts";
import { readModels } from "../src/models.ts";
import { LOWEST, Quality } from "../src/quality.ts";
import { newPlace, Road } from "../src/road.ts";
import { SCENERY, THEMES } from "../src/themes.ts";
import { Vehicle } from "../src/vehicle.ts";

const themes = Object.keys(THEMES) as ThemeName[];
const steps: Step[] = [{ role: "WARMUP", seconds: 300, fromPct: 50, toPct: 75 }, { role: "WORK", seconds: 900, fromPct: 120, toPct: 120 }, { role: "COOLDOWN", seconds: 300, fromPct: 50, toPct: 50 }];
function roadOf(seed: number, intensity = 100) {
  const road = new Road();
  road.setRoute(makeRoute(steps, new Clock(steps).position, intensity, seed), 0);
  return road;
}
const file = readFileSync(new URL("../models/models.glb", import.meta.url));
const models = readModels(new Uint8Array(file).buffer);
const shapes = makeShapes(models);

// Only the workout makes hills (VIEW-6).
test("the land never covers the road or its edges", () => {
  const road = roadOf(7);
  const place = newPlace();
  for (const theme of themes) {
    for (let m = 0; m < 17_000; m += 37) {
      road.place(m, place);
      for (let side = -6; side <= 6; side += 0.5) assert.ok(landHeight(theme, place, m, side, phaseOf(7)) < place.y - 0.01, `${theme} at ${m}, ${side}`);
    }
  }
});

test("the sea is always beside the coast road, also on a long climb", () => {
  const road = roadOf(3);
  const place = newPlace();
  for (let m = 0; m < 17_000; m += 23) {
    road.place(m, place);
    const shore = shoreAt(m, phaseOf(3));
    assert.ok(shore > 25 && shore < 45);
    // A headland stands in the water.
    if (headlandAt(m, phaseOf(3)) === 0) assert.ok(landHeight("coast", place, m, shore + 6, phaseOf(3)) < place.level + 1.5, "the water begins at the shore");
    assert.ok(landHeight("coast", place, m, shore - 5, phaseOf(3)) > place.level, "and the beach is dry");
  }
});

test("the land follows any road without being worked out again", () => {
  for (const theme of themes) {
    for (let m = 0; m < 3000; m += 71) {
      for (let side = -125; side <= 125; side += 9) {
        const ground = groundAt(theme, m, side, 2);
        const height = landHeight(theme, { y: 640, level: 610 }, m, side, 2);
        assert.ok(Math.abs(ground.y * 640 + ground.level * 610 + ground.own - height) < 1e-6);
      }
    }
  }
});

// The drivers in the packs are left out (VIEW-17).
test("every model of a world is in the file, and nothing else", () => {
  const used = new Set(themes.flatMap((theme) => SCENERY[theme].flatMap(({ plants }) => plants.flatMap(({ plant }) => plant))));
  for (const plant of used) assert.ok(shapes.plants[plant]?.getAttribute("position").count > 0, plant);
  const vehicles = ["kart", "future", "pickup", "tram"];
  for (const name of models.keys()) assert.ok(used.has(name as never) || vehicles.includes(name.split("/")[0]!), `${name} is not used`);
  assert.ok(![...models.keys()].some((name) => name.includes("character")));
});

// No part of the land beside a deck is above the road (VIEW-6).
test("a raised road stands clear of the land below it", () => {
  const road = roadOf(7);
  const place = newPlace();
  for (const theme of ["kart", "platformer", "neon", "city"] as const) {
    const heights: number[] = [];
    for (let m = 0; m < 17_000; m += 37) {
      road.place(m, place);
      for (const side of [-12, 0, 12]) heights.push(place.y - landHeight(theme, place, m, side, phaseOf(7)));
    }
    assert.ok(Math.min(...heights) > 0.3, theme);
  }
});

// Otherwise the houses would rise beside the road during a climb.
test("streets and houses near the road climb with it, and far land blends into the country", () => {
  for (const theme of ["neon", "city"] as const) {
    for (const side of [-45, -20, 12, 30, 55]) assert.deepEqual([groundAt(theme, 500, side, 2).y, groundAt(theme, 500, side, 2).level], [1, 0], `${theme} ${side}`);
    assert.equal(groundAt(theme, 500, 120, 2).level, 1);
  }
  for (const side of [-12, 12]) assert.equal(groundAt("platformer", 500, side, 2).level, 0);
});

/** Every number that a chunk sends to the GPU. */
function numbers(chunk: Chunk) {
  const all: number[][] = [];
  chunk.group.traverse((one) => {
    if (one instanceof THREE.InstancedMesh) all.push([one.count, ...one.instanceMatrix.array.slice(0, one.count * 16)]);
    else if (one instanceof THREE.Mesh) all.push([...one.geometry.getAttribute("position").array]);
  });
  return all;
}

// VIEW-13
test("the same seed gives the same land and plants, and another seed others", () => {
  for (const theme of themes) {
    const [a, b, other] = [new Chunk(shapes), new Chunk(shapes), new Chunk(shapes)];
    // This chunk was used elsewhere before.
    b.fill(31, roadOf(7), theme, 7, 3, 2);
    for (const chunk of [a, b]) chunk.fill(12, roadOf(7), theme, 7, 1, 0);
    other.fill(12, roadOf(8), theme, 8, 1, 0);
    assert.deepEqual(numbers(a), numbers(b));
    assert.notDeepEqual(numbers(a), numbers(other));
  }
});

// Only the heights change while a new road blends in (VIEW-9).
test("a new road leaves every plant beside it where it was", () => {
  const chunk = new Chunk(shapes);
  chunk.fill(60, roadOf(7), "mountain", 7, 0, 0);
  const before = numbers(chunk);
  chunk.settle(roadOf(7, 130), 0, 0, true);
  const again = new Chunk(shapes);
  again.fill(60, roadOf(7, 130), "mountain", 7, 0, 0);
  assert.deepEqual(numbers(chunk), numbers(again), "as if it had always been so");
  const after = numbers(chunk);
  assert.notDeepEqual(before, after);
  before.forEach((mesh, i) => assert.equal(mesh.length, after[i]!.length));
  // The last is grass or stones: x and z of each matrix.
  const [old, now] = [before.at(-1)!, after.at(-1)!];
  for (let at = 1; at < old.length; at += 16) for (const part of [12, 14]) assert.ok(Math.abs(old[at + part]! - now[at + part]!) < 1e-3);
});

test("all numbers are real, in every theme and scenery", () => {
  const road = roadOf(5);
  const chunk = new Chunk(shapes);
  for (const theme of themes) {
    for (let kind = 0; kind < SCENERY[theme].length; kind++) {
      for (let index = 0; index < 8; index++) {
        chunk.fill(index, road, theme, 5, kind, (kind + 3) % 4);
        for (const mesh of numbers(chunk)) assert.ok(mesh.every(Number.isFinite));
      }
    }
  }
  const vehicle = new Vehicle(models);
  for (const theme of themes) {
    vehicle.setTheme(theme);
    vehicle.update(1 / 60, 12, 0.1, true, true);
    vehicle.group.traverse((one) => {
      if (one instanceof THREE.Mesh) assert.ok([...one.geometry.getAttribute("position").array].every(Number.isFinite));
    });
  }
});

/** `seconds` of frames that each take `ms`. */
function show(quality: Quality, seconds: number, ms: number) {
  for (let left = seconds * 1000; left > 0; left -= ms) quality.tell(ms);
}

// VIEW-14
test("detail goes step by step while the picture is slow, and comes back slowly", () => {
  const quality = new Quality();
  show(quality, 20, 16.7);
  assert.equal(quality.level, 0);
  show(quality, 7, 25);
  assert.equal(quality.level, 1, "the first step after two slow windows");
  show(quality, 60, 40);
  assert.equal(quality.level, LOWEST);
  show(quality, 50, 16.7);
  assert.equal(quality.level, LOWEST, "not at once");
  show(quality, 20, 16.7);
  assert.equal(quality.level, LOWEST - 1);
});

test("one long picture changes nothing, but many do", () => {
  const quality = new Quality();
  show(quality, 10, 16.7);
  quality.tell(400);
  show(quality, 20, 16.7);
  assert.equal(quality.level, 0);
  // Fast on average, but it stutters.
  for (let i = 0; i < 600; i++) quality.tell(i % 10 === 0 ? 34 : 14);
  assert.ok(quality.level > 0);
});

test("detail that was too much is tried again later each time", () => {
  const quality = new Quality();
  const speed = () => (quality.level < 2 ? 25 : 16.7);
  let changes = 0;
  let last = 0;
  for (let ms = 0; ms < 90 * 60_000; ) {
    quality.tell(speed());
    ms += speed();
    if (quality.level !== last) changes++;
    last = quality.level;
  }
  assert.ok(changes < 24, `${changes} changes in 90 minutes`);
});

test("a warm tablet gets less detail at once, and it stays so until it has cooled", () => {
  const quality = new Quality();
  quality.warm(2);
  assert.equal(quality.level, 2);
  show(quality, 300, 16.7);
  assert.equal(quality.level, 2);
  quality.warm(0);
  show(quality, 120, 16.7);
  assert.equal(quality.level, 2, "heat comes back slowly");
  show(quality, 70, 16.7);
  assert.equal(quality.level, 1);
});

test("a tablet that gets warm again and again changes its detail only a few times", () => {
  const quality = new Quality();
  let changes = 0;
  let last = 0;
  let heat = 0;
  for (let second = 0; second < 90 * 60; second++) {
    // The device warms up with all detail and cools without it.
    heat += quality.level === 0 ? 1 : -1.5;
    if (heat > 120) quality.warm(2);
    if (heat < 60) quality.warm(0);
    show(quality, 1, 16.7);
    if (quality.level !== last) changes++;
    last = quality.level;
  }
  assert.ok(changes < 30, `${changes} changes in 90 minutes`);
});

test("a break in the background is not a slow picture", () => {
  const quality = new Quality();
  for (let i = 0; i < 20; i++) {
    show(quality, 1.5, 40);
    quality.rest();
  }
  assert.equal(quality.level, 0);
});

// This is the table in requirements section 6 (VIEW-12).
test("rain and snow fall only where a theme allows them", () => {
  const allowing = (weather: "rain" | "snow") => themes.filter((theme) => THEMES[theme].weathers.includes(weather)).sort();
  assert.deepEqual(allowing("snow"), ["city", "forest", "kart", "mountain", "plains", "platformer"]);
  assert.deepEqual(allowing("rain"), ["city", "forest", "kart", "mountain", "neon", "plains", "platformer"]);
});

// VIEW-14
test("less detail means fewer drops and flakes, but never none", () => {
  const falling = new Falling();
  const light = new THREE.Color(0x888888);
  for (const weather of ["clear", "cloudy", "fog"] as const) {
    falling.set(weather, light, false);
    assert.equal(falling.count, 0);
  }
  for (const weather of ["rain", "snow"] as const) {
    falling.set(weather, light, false);
    const counts = Array.from({ length: LOWEST + 1 }, (_, level) => (falling.thin(level), falling.count));
    assert.ok(counts[1]! <= counts[0]! / 2);
    counts.reduce((before, count) => (assert.ok(count > 0 && count <= before), count));
  }
});

// They keep falling while the vehicle stands still, and 90 minutes change nothing (VIEW-9).
test("rain keeps falling at a stop, and its numbers stay small on a long ride", () => {
  const falling = new Falling();
  falling.set("rain", new THREE.Color(0x888888), true);
  const camera = new THREE.Vector3(0, 4, 8);
  const { moved, streak } = falling.mesh.material.uniforms as { moved: { value: THREE.Vector3 }; streak: { value: THREE.Vector3 } };
  falling.update(1 / 60, 0, 0, 0, camera, 0);
  const before = moved.value.y;
  falling.update(1 / 60, 0, 0, 0, camera, 0);
  assert.notEqual(moved.value.y, before);
  assert.ok(streak.value.y < 0 && streak.value.z === 0, "straight down at a stop");
  for (let i = 0; i < 90 * 60 * 10; i++) falling.update(0.1, 0.4, 0.05, -1.2, camera, 0.3);
  for (const value of moved.value.toArray()) assert.ok(value >= 0 && value <= 1);
  assert.ok(streak.value.z > 0, "towards the camera while driving");
  const speed = streak.value.z;
  falling.update(0.1, 5000, 0, 0, camera, 0);
  assert.equal(streak.value.z, speed, "a jump is no speed");
});
