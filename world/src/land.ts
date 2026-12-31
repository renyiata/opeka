import type { ThemeName } from "./messages.ts";
import { ease, type Place } from "./road.ts";

export const HALF_ROAD_M = 4;
const mix = (a: number, b: number, part: number) => a + (b - a) * part;

/** A phase from the seed, so that two rides don't have their hills and bays in the same places. */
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

/**
 * A road that stands above the land on a deck: the width and thickness of the deck. Without `thick` its walls reach
 * down to the land.
 */
export interface Deck {
  half: number;
  thick?: number;
}
export const DECKS: Partial<Record<ThemeName, Deck>> = {
  kart: { half: 5.2, thick: 0.9 },
  platformer: { half: 8.6 },
  neon: { half: 5.6 },
  city: { half: 5.6 },
};
export const DECK_BELOW_M = 0.07;

/** The platformer: how far from the road the meadow ends in the water. */
const meadowAt = (m: number, side: number, phase: number) => 52 + 16 * Math.sin(m * 0.011 + phase + (side > 0 ? 2 : 0));

/** Up to this distance from the road, the streets and houses of a city are as steep as the road. */
const STREET_M = 55;

const BEACH_M = 19;
const BEACH_SLOPE = 0.065;

/**
 * Height = `y` × the road + `level` × the sea + `own`. The sea is one flat plane at the height for the current place of
 * the vehicle, and moves up with it. So the GPU moves all land to that same height: see LIFT in surface.ts.
 */
export interface Ground {
  y: number;
  level: number;
  own: number;
}

const [FLAT, UP_Y, UP_LEVEL] = [{ y: 0, level: 0 }, { y: 1, level: 0 }, { y: 0, level: 1 }];

/** The formula works for every road and sea level, so blending to another road needs no new land (VIEW-9). */
export function groundAt(theme: ThemeName, m: number, side: number, phase: number): Ground {
  const own = landHeight(theme, FLAT, m, side, phase);
  return { y: landHeight(theme, UP_Y, m, side, phase) - own, level: landHeight(theme, UP_LEVEL, m, side, phase) - own, own };
}

/**
 * The height of the land at a place beside the road. Next to the road it is always just below it, so nothing here can
 * look like a hill that the workout doesn't have (VIEW-6). It must stay linear in `y` and `level`: see [groundAt].
 */
export function landHeight(theme: ThemeName, at: Pick<Place, "y" | "level">, m: number, side: number, phase: number): number {
  const far = Math.abs(side);
  // Beside a deck the land climbs with the road, or houses would rise beside it during a climb. Far to the side it only
  // follows the slow rise of the sea level. The kart world has nothing near the road that needs this.
  switch (theme) {
    case "kart":
      return at.level - 16 + 3.5 * Math.sin(m * 0.052 + phase) * Math.sin(side * 0.061 + m * 0.013) + 1.5 * Math.sin(m * 0.12 - side * 0.1);
    case "platformer":
    {
      // A hillside from the road down to the meadow by the water.
      const edge = meadowAt(m, side, phase);
      const wavy = 0.4 * Math.sin(m * 0.05 + side * 0.07);
      return mix(mix(at.y - 1.7, at.level + 1.3, ease((far - 13) / (edge - 17))) + wavy, at.level - 2.5, ease((far - edge) / 9));
    }
    case "neon":
      return mix(at.y - 10, at.level - 7, ease((far - STREET_M) / 60));
    case "city":
      return mix(at.y - 0.9, at.level + 2.1, ease((far - STREET_M) / 60));
    default:
  }
  const road = at.y - (far > HALF_ROAD_M ? 0.12 : 0.02);
  if (far <= 6) return road;
  const away = ease((far - 8) / 95);
  const bumps = ease((far - 7) / 30) * (0.9 * Math.sin(m * 0.047 - side * 0.08) + 0.5 * Math.sin(m * 0.11 + side * 0.17));
  if (theme === "forest") {
    const down = (at.level - at.y - 2) * 0.7 * away;
    const up = 1.1 * ease((far - 6.5) / 5) + 17 * ease((far - 12) / 100) * (0.75 + 0.25 * Math.sin(m * 0.017 + side * 0.04));
    return road + mix(down, up, riseAt(m, side, phase)) + bumps * 1.2;
  }
  if (theme === "plains") return road + (at.level + 1.5 - at.y) * ease((far - 30) / 90) + bumps * 0.45;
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
