/**
 * The limits for the picture (VIEW-14), chosen in the app's settings. quality.ts reduces the detail when the tablet is
 * slow or warm.
 */
export interface Preset {
  /** The resolution along the longer side of the picture, in pixels. */
  longSide: number;
  /** The size of the shadow map. 0: only a contact shadow under the vehicle. */
  shadowMap: number;
  /** The view distance in meters. Fog ends before it. */
  viewM: number;
  hasGrass: boolean;
  /** The number of drops or flakes. */
  falling: number;
  anisotropy: number;
}
export type PresetName = "low" | "high";
export const PRESETS: Record<PresetName, Preset> = {
  low: { longSide: 1280, shadowMap: 0, viewM: 300, hasGrass: false, falling: 325, anisotropy: 2 },
  high: { longSide: 2200, shadowMap: 2048, viewM: 400, hasGrass: true, falling: 1300, anisotropy: 8 },
};
export const FARTHEST_M = Math.max(...Object.values(PRESETS).map((preset) => preset.viewM));
/** The size of the square that the shadow map covers, in meters. */
export const SHADOWS_M = 92;

/** Parts that can be turned off to measure their cost. The app has the same names in ViewFeed.kt. */
export const TOGGLES = ["cap", "ao", "blobs", "skies", "haze", "lights", "ground", "cue"] as const;
export type Toggle = (typeof TOGGLES)[number];
