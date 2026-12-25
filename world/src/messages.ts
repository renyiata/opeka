/** What the app and the view tell each other (docs/architecture.md section 10). Nothing else is accepted (VIEW-2, VIEW-3). */

export type TimeOfDay = "dawn" | "midday" | "sunset" | "night";
export const TIMES: readonly TimeOfDay[] = ["dawn", "midday", "sunset", "night"];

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
  | { type: "world"; time: TimeOfDay }
  | { type: "route"; route: Route }
  /** Where the workout is, whether its clock runs, and whether I am on target. */
  | { type: "state"; m: number; moving: boolean; onTarget: boolean };

export type FromView =
  | { type: "ready" }
  | { type: "error"; reason: "no_graphics" | "context_lost" | "script" }
  | { type: "performance"; fps: number; slowestMs: number };
