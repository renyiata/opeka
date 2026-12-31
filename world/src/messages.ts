import type { PresetName, Toggle } from "./options.ts";

/**
 * The messages between the app and the view (docs/architecture.md section 10). Nothing else is accepted (VIEW-2,
 * VIEW-3).
 */

export type TimeOfDay = "dawn" | "midday" | "sunset" | "dusk" | "night";
export type Weather = "clear" | "cloudy" | "fog" | "rain" | "snow";
export type ThemeName = "mountain" | "coast" | "forest" | "kart" | "platformer" | "neon" | "city" | "plains";

export interface Point {
  m: number;
  value: number;
}

/** Made by RouteGenerator.kt. */
export interface Route {
  version: number;
  seed: number;
  speedMps: number;
  fromM: number;
  endM: number;
  startM: number | null;
  finishM: number | null;
  slopes: Point[];
  headings: Point[];
  scenery: Point[];
  intervals: number[];
}

export type ToView =
  /**
   * `least` is the least detail reduction, because the tablet is warm: see quality.ts. `off` lists the parts that were
   * turned off to compare.
   */
  | { type: "world"; theme: ThemeName; time: TimeOfDay; weather: Weather; least: number; preset: PresetName; off: Toggle[] }
  | { type: "route"; route: Route }
  /** The position in the workout, whether its clock runs, and whether the rider is on target. */
  | { type: "state"; m: number; moving: boolean; onTarget: boolean };

export type FromView =
  | { type: "ready" }
  | { type: "error"; reason: "no_graphics" | "context_lost" | "script" }
  /**
   * Averages of the last seconds. The GPU time is null where the browser doesn't measure it. `level` is that of
   * quality.ts.
   */
  | {
    type: "performance"; fps: number; slowestMs: number; cpuMs: number; slowestCpuMs: number; gpuMs: number | null;
    level: number; width: number; height: number; refreshHz: number; calls: number; triangles: number;
  };
