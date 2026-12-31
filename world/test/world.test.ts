import assert from "node:assert/strict";
import { test } from "node:test";
import { Clock, type Step } from "../preview/clock.ts";
import { makeRoute } from "../preview/generator.ts";
import { FakeRide } from "../preview/ride.ts";
import samples from "../preview/samples.json" with { type: "json" };
import { config } from "../src/config.ts";
import type { ToView } from "../src/messages.ts";
import { Motion } from "../src/motion.ts";
import { newPlace, Road } from "../src/road.ts";

const step = (role: Step["role"], seconds: number, fromPct: number, toPct = fromPct): Step => ({ role, seconds, fromPct, toPct });
const steps = [step("WARMUP", 300, 50, 75), step("WORK", 300, 95), step("RECOVER", 120, 55), step("WORK", 300, 120), step("COOLDOWN", 300, 50)];

function roughly(actual: unknown, expected: unknown, path = "route") {
  if (typeof expected === "number" && typeof actual === "number") assert.ok(Math.abs(actual - expected) < 0.002, `${path}: ${actual}, not ${expected}`);
  else if (expected && typeof expected === "object") {
    assert.equal(Object.keys(actual as object).length, Object.keys(expected).length, path);
    for (const [key, value] of Object.entries(expected)) roughly((actual as Record<string, unknown>)[key], value, `${path}.${key}`);
  } else assert.equal(actual, expected, path);
}

// VIEW-13
test("the preview makes the same roads as the app", () => {
  assert.ok(samples.samples.length >= 20);
  for (const one of samples.samples) roughly(makeRoute(one.steps as Step[], one.position, one.intensity, one.seed), one.route, one.name);
});

// VIEW-6
test("the drawn road climbs as steeply as the route says", () => {
  const road = new Road();
  road.setRoute(makeRoute(steps, new Clock(steps).position, 100, 7), 0);
  const slope = (seconds: number) => Math.round(road.place(seconds * config.speedMps, newPlace()).slope * 1000) / 10;
  assert.deepEqual([450, 660, 870, 1200].map(slope), [7, -1, 12, -2]);
});

// The land and the sea rise with the road.
test("land and sea stay just below the road that can be seen", () => {
  const road = new Road();
  const long = [step("STEADY", 5400, 75), step("RECOVER", 600, 40), step("WORK", 600, 130)];
  road.setRoute(makeRoute(long, new Clock(long).position, 100, 3), 0);
  const [here, there] = [newPlace(), newPlace()];
  for (let m = 0; m < 6600 * config.speedMps; m += 97) {
    road.place(m, here);
    for (let ahead = 0; ahead <= config.viewM; ahead += 40) assert.ok(road.place(m + ahead, there).y > here.level + 2.9, `at ${m}`);
    assert.ok(here.y - here.level < 60, `at ${m}: ${here.y - here.level}`);
  }
  assert.ok(road.place(5400 * config.speedMps, here).y > 1900);
});

// VIEW-9
test("a change during the ride never makes the road jump", () => {
  const clock = new Clock(steps);
  const road = new Road();
  clock.advance(280_000);
  const m = 280 * config.speedMps;
  road.setRoute(makeRoute(steps, clock.position, 100, 7), m);
  const heights = () => [0, 50, 200, 390].map((ahead) => road.place(m + ahead, newPlace()).y);
  const changes: (() => number)[] = [() => 110, () => (clock.extend(), 110), () => (clock.skip(), 110), () => 90];
  for (const change of changes) {
    const before = heights();
    const finish = road.finishM!;
    road.setRoute(makeRoute(steps, clock.position, change(), 7), m);
    const now = heights();
    before.forEach((y, i) => assert.ok(Math.abs(y - now[i]!) < 1e-6));
    assert.ok(Math.abs(road.finishM! - finish) < 1e-6);
    let last = now;
    for (let t = 0; t < 2.1; t += 1 / 60) {
      road.update(1 / 60);
      const next = heights();
      assert.ok(Math.abs(next[0]! - last[0]!) < 1e-6, "the road stays under the vehicle");
      next.forEach((y, i) => assert.ok(Math.abs(y - last[i]!) < 1));
      last = next;
    }
    assert.ok(!road.isBlending);
    assert.equal(road.finishM, road.route!.finishM);
  }
});

// VIEW-9
test("the bends stay where they are", () => {
  const clock = new Clock(steps);
  const road = new Road();
  road.setRoute(makeRoute(steps, clock.position, 100, 7), 0);
  const { x, z } = road.place(9000, newPlace());
  clock.extend();
  road.setRoute(makeRoute(steps, clock.position, 120, 7), 0);
  const now = road.place(9000, newPlace());
  assert.ok(Math.abs(now.x - x) < 1e-6 && Math.abs(now.z - z) < 1e-6);
});

/** Drives like the tablet: 60 frames and 4 messages a second. */
function drive(motion: Motion, fromM: number, seconds: number, moving: boolean) {
  let last = motion.m;
  let m = fromM;
  for (let i = 0; i < seconds * 60; i++) {
    if (i % 15 === 0) motion.tell(m, moving, 12);
    motion.update(1 / 60);
    if (moving) m += 12 / 60;
    assert.ok(motion.m >= last - 1e-9, "never backwards");
    assert.ok(motion.m - last < 0.5, "never a jump");
    last = motion.m;
  }
  return m;
}

// VIEW-5, VIEW-9
test("the vehicle follows the workout, stops gently and finds its place again", () => {
  const motion = new Motion();
  let m = drive(motion, 0, 20, true);
  assert.ok(Math.abs(motion.m - m) < 0.5);
  drive(motion, m, 5, false);
  assert.equal(motion.speed, 0);
  assert.ok(motion.m - m > 5 && motion.m - m < 15, `rolled ${motion.m - m} m`);
  m = drive(motion, m, 20, true);
  assert.ok(Math.abs(motion.m - m) < 0.5, `${motion.m - m} m off`);
});

test("after a restart it is at once where the workout is", () => {
  const motion = new Motion();
  motion.tell(5000, true, 12);
  assert.equal(motion.m, 5000);
  motion.tell(9000, true, 12);
  motion.update(1 / 60);
  assert.ok(motion.m >= 9000);
});

// VIEW-3, VIEW-10
test("the view is told only where it is, whether it moves and whether the rider is on target", () => {
  const sent: ToView[] = [];
  const ride = new FakeRide(steps, 7, (message) => sent.push(message));
  ride.set("Riding");
  ride.advance(250);
  assert.deepEqual(sent.at(-1), { type: "state", m: 3, moving: true, onTarget: true });
  ride.set("Cadence too low");
  assert.deepEqual(sent.at(-1), { type: "state", m: 3, moving: true, onTarget: false });
  for (const status of ["Paused", "Reconnecting"] as const) {
    ride.set(status);
    ride.advance(1000);
    assert.deepEqual(sent.at(-1), { type: "state", m: 3, moving: false, onTarget: false });
  }
});

// VIEW-7
test("a ramp test has no finish until the rider stops", () => {
  const ride = new FakeRide([step("WARMUP", 60, 50), step("TEST", 60, 50), step("TEST", 60, 56), step("COOLDOWN", 60, 50)], 7, () => {});
  ride.set("Riding");
  ride.advance(90_000);
  assert.equal(ride.route.finishM, null);
  ride.set("Paused");
  assert.equal(ride.route.finishM, 90 * config.speedMps);
  assert.equal(ride.clock.step?.role, "COOLDOWN");
});
