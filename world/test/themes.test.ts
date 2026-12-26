import assert from "node:assert/strict";
import { test } from "node:test";
import * as THREE from "three";
import { Clock, type Step } from "../preview/clock.ts";
import { makeRoute } from "../preview/generator.ts";
import { Chunk, makeShapes } from "../src/chunk.ts";
import { groundAt, headlandAt, landHeight, phaseOf, shoreAt } from "../src/land.ts";
import type { ThemeName } from "../src/messages.ts";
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
const shapes = makeShapes();

// VIEW-6: only the workout makes hills
test("the land never covers the road or its edges", () => {
  const road = roadOf(7);
  const place = newPlace();
  for (const theme of themes) {
    for (let m = 0; m < 17_000; m += 37) {
      road.place(m, place);
      for (let side = -6; side <= 6; side += 0.5) assert.ok(landHeight(theme, place, m, side, phaseOf(7)) < place.y - 0.05, `${theme} at ${m}, ${side}`);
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

/** Every number that a chunk gives to the graphics chip. */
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
    // One of them was used elsewhere before.
    b.fill(31, roadOf(7), theme, 7, 3, 2);
    for (const chunk of [a, b]) chunk.fill(12, roadOf(7), theme, 7, 1, 0);
    other.fill(12, roadOf(8), theme, 8, 1, 0);
    assert.deepEqual(numbers(a), numbers(b));
    assert.notDeepEqual(numbers(a), numbers(other));
  }
});

// VIEW-9: only the heights change while a new road blends in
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
  const vehicle = new Vehicle();
  for (const theme of themes) {
    vehicle.setTheme(theme);
    vehicle.update(1 / 60, 12, 0.1, true, true);
    vehicle.group.traverse((one) => {
      if (one instanceof THREE.Mesh) assert.ok([...one.geometry.getAttribute("position").array].every(Number.isFinite));
    });
  }
});

/** `seconds` of pictures that each take `ms`. */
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
  show(quality, 70, 16.7);
  assert.equal(quality.level, 1);
});

test("a break in the background is not a slow picture", () => {
  const quality = new Quality();
  for (let i = 0; i < 20; i++) {
    show(quality, 1.5, 40);
    quality.rest();
  }
  assert.equal(quality.level, 0);
});
