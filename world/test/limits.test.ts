import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import * as THREE from "three";
import { Clock, type Step } from "../preview/clock.ts";
import { makeRoute } from "../preview/generator.ts";
import { newAir } from "../src/air.ts";
import { Chunk, CHUNK_M, makeShapes } from "../src/chunk.ts";
import { Far } from "../src/far.ts";
import { boost, gate } from "../src/gates.ts";
import type { ThemeName } from "../src/messages.ts";
import { readModels } from "../src/models.ts";
import { PRESETS } from "../src/options.ts";
import { Road } from "../src/road.ts";
import { Sky } from "../src/sky.ts";
import { SCENERY, THEMES } from "../src/themes.ts";
import { Vehicle } from "../src/vehicle.ts";

// This is not a limit of the tablet, only a warning when something grows by accident.
const [MOST_CALLS, MOST_TRIANGLES] = [200, 520_000];
const steps: Step[] = [{ role: "WARMUP", seconds: 300, fromPct: 50, toPct: 75 }, { role: "WORK", seconds: 1500, fromPct: 95, toPct: 95 }];
const models = readModels(new Uint8Array(readFileSync(new URL("../models/models.glb", import.meta.url))).buffer);
const shapes = makeShapes(models);

interface Cost { calls: number; triangles: number }
/** The GPU's work for this object, once for the picture and once more for its shadows. */
function costOf(all: THREE.Object3D, withShadows = false): Cost {
  const cost = { calls: 0, triangles: 0 };
  all.traverseVisible((one) => {
    if (one instanceof THREE.Points) cost.calls++;
    if (!(one instanceof THREE.Mesh)) return;
    const shape = one.geometry as THREE.BufferGeometry;
    const corners = Math.min(shape.getIndex()?.count ?? shape.getAttribute("position").count, shape.drawRange.count);
    const times = (one instanceof THREE.InstancedMesh ? one.count : 1) * (withShadows ? 1 : 0) + (one instanceof THREE.InstancedMesh ? one.count : 1) * (withShadows && !one.castShadow ? -1 : 0);
    if (withShadows ? times === 0 : one instanceof THREE.InstancedMesh && one.count === 0) return;
    cost.calls++;
    cost.triangles += (corners / 3) * (one instanceof THREE.InstancedMesh ? one.count : 1);
  });
  return cost;
}

// The most expensive place anywhere, with both gates, on High (VIEW-14).
test("no place in any world costs far more to draw than today, with shadows", () => {
  const seeds = 3;
  for (const theme of Object.keys(THEMES) as ThemeName[]) {
    const time = theme === "coast" ? "dusk" : "night";
    const sky = new Sky(new THREE.Scene(), new THREE.Texture(), newAir());
    sky.set(theme, time, "clear");
    const far = new Far(new THREE.Texture(), newAir());
    far.set(theme, sky);
    const vehicle = new Vehicle(models);
    vehicle.setTheme(theme);
    vehicle.setLamps(true);
    vehicle.update(1 / 60, 12, 0, true, true);
    const fixed = [sky.group, far.group, vehicle.group, gate(1, false, newAir()), gate(1, true, newAir()), ...(theme === "kart" ? [boost(newAir()), boost(newAir())] : [])].map((one) => costOf(one));
    // Dust and specks.
    fixed.push(costOf(vehicle.group, true), { calls: 2, triangles: 0 });
    const chunk = new Chunk(shapes);
    let most = { calls: 0, triangles: 0 };
    for (let seed = 1; seed <= seeds; seed++) {
      const road = new Road();
      road.setRoute(makeRoute(steps, new Clock(steps).position, 100, seed), 0);
      for (let kind = 0; kind < SCENERY[theme].length; kind++) {
        const costs = Array.from({ length: 24 }, (_, i) => {
          chunk.fill(i + 40 * kind, road, theme, seed, kind, kind);
          chunk.castShadows(true);
          chunk.showSoft(true, true);
          return [costOf(chunk.group), costOf(chunk.group, true)] as const;
        });
        // 40 m behind the camera, 420 m ahead of it, and shadows in the first two pieces.
        const seen = Math.ceil((PRESETS.high.viewM * 0.95 + 40 + 40) / CHUNK_M) + 1;
        for (let first = 0; first + seen <= costs.length; first++) {
          const parts = [...fixed, ...costs.slice(first, first + seen).map(([one]) => one), ...costs.slice(first, first + 2).map(([, one]) => one)];
          for (const what of ["calls", "triangles"] as const) most = { ...most, [what]: Math.max(most[what], parts.reduce((sum, one) => sum + one[what], 0)) };
        }
        if (process.env.VERBOSE) console.log(theme, kind, most.calls, Math.round(most.triangles / 1000));
      }
    }
    assert.ok(most.calls <= MOST_CALLS && most.triangles <= MOST_TRIANGLES, `${theme}: ${most.calls} calls, ${Math.round(most.triangles)} triangles`);
  }
});
