/** How much is drawn at most (VIEW-14). Chosen in the app's settings: High on a tablet, Low on a phone. quality.ts takes away from it. */
export interface Preset {
  /** Pixels along the longer side of the picture. */
  longSide: number;
  /** 0: only a soft dark spot under the vehicle. */
  shadowMap: number;
  /** How far ahead things are drawn. Fog ends before it. */
  viewM: number;
  hasGrass: boolean;
  /** Drops or flakes. */
  falling: number;
  anisotropy: number;
}
export type PresetName = "low" | "high";
export const PRESETS: Record<PresetName, Preset> = {
  low: { longSide: 1280, shadowMap: 0, viewM: 300, hasGrass: false, falling: 325, anisotropy: 2 },
  high: { longSide: 2200, shadowMap: 2048, viewM: 400, hasGrass: true, falling: 1300, anisotropy: 8 },
};
export const FARTHEST_M = Math.max(...Object.values(PRESETS).map((preset) => preset.viewM));
/** The shadows cover a square of this size. */
export const SHADOWS_M = 92;

/** What can be turned off to find out what it costs. The app has the same names in ViewFeed.kt. */
export const TOGGLES = ["cap", "ao", "blobs", "skies", "haze", "lights", "ground", "cue"] as const;
export type Toggle = (typeof TOGGLES)[number];
