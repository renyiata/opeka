import type { ThemeName } from "./messages.ts";
import { ease, type Place } from "./road.ts";

export const HALF_ROAD_M = 4;
const mix = (a: number, b: number, part: number) => a + (b - a) * part;

/** So that two rides don't have their hills and bays in the same places. */
export const phaseOf = (seed: number) => ((seed >>> 0) % 997) / 997 * 2 * Math.PI;

/** The coast: how far right of the road the water begins. */
export const shoreAt = (m: number, phase: number) => 35 + 6 * Math.sin(m * 0.0093 + phase) + 2 * Math.sin(m * 0.031 + phase);

/** The coast, 0 to 1: how much of a headland stands in the sea here. */
export const headlandAt = (m: number, phase: number) => ease((Math.sin(m * 0.0061 + 2 * phase) - 0.7) / 0.3);

/** The mountain, 0 to 1: whether the slope beside the road goes up here, or down to the valley. The sides take turns. */
export function riseAt(m: number, side: number, phase: number) {
  const left = Math.sin(m * 0.0052 + phase);
  return ease(0.5 + 1.2 * (side < 0 ? left : -left));
}

const BEACH_M = 19;
const BEACH_SLOPE = 0.065;

/** Height = `y` × the road + `level` × the sea + `own`. */
export interface Ground {
  y: number;
  level: number;
  own: number;
}

const [FLAT, UP_Y, UP_LEVEL] = [{ y: 0, level: 0 }, { y: 1, level: 0 }, { y: 0, level: 1 }];

/** The height for every road and every sea, so a road that blends into another needs no new land (VIEW-9). */
export function groundAt(theme: ThemeName, m: number, side: number, phase: number): Ground {
  const own = landHeight(theme, FLAT, m, side, phase);
  return { y: landHeight(theme, UP_Y, m, side, phase) - own, level: landHeight(theme, UP_LEVEL, m, side, phase) - own, own };
}

/**
 * Height of the land at a place beside the road. Next to the road it is always just below it, so nothing here can look
 * like a hill that the workout doesn't have (VIEW-6). It must stay linear in `y` and `level`: see [groundAt].
 */
export function landHeight(theme: ThemeName, at: Pick<Place, "y" | "level">, m: number, side: number, phase: number): number {
  const far = Math.abs(side);
  const road = at.y - (far > HALF_ROAD_M ? 0.12 : 0.06);
  if (far <= 6) return road;
  const away = ease((far - 8) / 95);
  const bumps = ease((far - 7) / 30) * (0.9 * Math.sin(m * 0.047 - side * 0.08) + 0.5 * Math.sin(m * 0.11 + side * 0.17));
  if (theme === "mountain") {
    const down = (at.level - at.y - 4) * away;
    const up = 2.4 * ease((far - 6.5) / 4) + 52 * ease((far - 9) / 125) * (0.8 + 0.2 * Math.sin(m * 0.013 + side * 0.03));
    return road + mix(down, up, riseAt(m, side, phase)) + bumps * (1 + away);
  }
  if (side < 0) return road + 34 * ease((far - 12) / 125) * (0.55 + 0.45 * Math.sin(m * 0.0043 + phase)) + bumps;
  const shore = shoreAt(m, phase);
  const beach = at.level + Math.max(-4, (shore - side) * BEACH_SLOPE);
  const inland = shore - BEACH_M;
  const low = side >= inland ? beach : mix(road, at.level + BEACH_M * BEACH_SLOPE, ease((side - 6) / (inland - 6))) + bumps * 0.4;
  const rock = Math.exp(-(((side - 68) / 24) ** 2)) * (21 + 5 * Math.sin(m * 0.05) + 3 * Math.sin(side * 0.21 + m * 0.02));
  return low + headlandAt(m, phase) * rock;
}
