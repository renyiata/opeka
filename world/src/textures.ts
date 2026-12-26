import * as THREE from "three";
import type { ThemeName } from "./messages.ts";
import { mulberry } from "./random.ts";

/** Smooth noise that repeats without a seam. Values from 0 to 1. */
export function noise(size: number, seed: number, first: number, octaves: number): Float32Array {
  const random = mulberry(seed);
  const out = new Float32Array(size * size);
  let total = 0;
  for (let octave = 0, cells = first, strength = 1; octave < octaves; octave++, cells *= 2, strength /= 2) {
    const grid = Float32Array.from({ length: cells * cells }, random);
    total += strength;
    for (let y = 0; y < size; y++) {
      const v = (y / size) * cells;
      const [y0, fy] = [Math.floor(v), soft(v % 1)];
      for (let x = 0; x < size; x++) {
        const u = (x / size) * cells;
        const [x0, fx] = [Math.floor(u), soft(u % 1)];
        const at = (i: number, j: number) => grid[((y0 + j) % cells) * cells + ((x0 + i) % cells)]!;
        const top = at(0, 0) + (at(1, 0) - at(0, 0)) * fx;
        const bottom = at(0, 1) + (at(1, 1) - at(0, 1)) * fx;
        out[y * size + x]! += (top + (bottom - top) * fy) * strength;
      }
    }
  }
  return out.map((value) => value / total);
}

const soft = (t: number) => t * t * (3 - 2 * t);

let anisotropy = 8;
const all: THREE.Texture[] = [];
/** How sharp surfaces stay at a flat angle. For all pictures, also those that are made later. */
export function setAnisotropy(to: number) {
  if (to === anisotropy) return;
  anisotropy = to;
  for (const one of all) Object.assign(one, { anisotropy: to, needsUpdate: true });
}

function texture(size: number, isColor: boolean, pixel: (i: number, x: number, y: number) => readonly [number, number, number, number]) {
  const data = new Uint8Array(size * size * 4);
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) data.set(pixel(y * size + x, x, y).map((value) => Math.round(255 * Math.min(1, Math.max(0, value)))), (y * size + x) * 4);
  const made = new THREE.DataTexture(data, size, size);
  made.wrapS = made.wrapT = THREE.RepeatWrapping;
  made.magFilter = THREE.LinearFilter;
  made.minFilter = THREE.LinearMipmapLinearFilter;
  made.generateMipmaps = true;
  made.anisotropy = anisotropy;
  all.push(made);
  if (isColor) made.colorSpace = THREE.SRGBColorSpace;
  made.needsUpdate = true;
  return made;
}

/** Four different noises in one picture, for the clouds and the waves. */
export function noiseTexture() {
  const [a, b, c, d] = [noise(256, 11, 6, 5), noise(256, 12, 6, 5), noise(256, 13, 4, 5), noise(256, 14, 24, 3)];
  return texture(256, false, (i) => [a[i]!, b[i]!, c[i]!, d[i]!]);
}

/** How large the picture of the land is on the ground. */
export const LAND_PICTURE_M = 12.5;

/**
 * Three patterns for the land, for surface.ts: red is grass seen from above, green is bare ground with small stones, blue are clouds.
 * Drawn with clear edges and not as noise, or it would look smeared close to the camera. Alpha is the plain picture from before.
 */
export function landTexture() {
  const size = 1024;
  const random = mulberry(23);
  const [rough, fine, plainRough, plainFine] = [noise(512, 24, 6, 4), noise(512, 25, 40, 2), noise(256, 21, 5, 5), noise(256, 22, 48, 3)];
  const [grass, ground, puffs] = [new Float32Array(size * size), new Float32Array(size * size), new Float32Array(size * size)];
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const small = (y >> 1) * 512 + (x >> 1);
      grass[y * size + x] = 0.8 + 0.1 * (rough[small]! - 0.5);
      ground[y * size + x] = 0.84 + 0.16 * (rough[small]! - 0.5) + 0.05 * (fine[small]! - 0.5);
    }
  }
  const wrap = (value: number) => ((value % size) + size) % size;
  /** One leaf: broad at its foot, a point at its end, and lighter towards it. */
  const leaf = (x: number, y: number, angle: number, long: number, wide: number, from: number, to: number) => {
    const [dx, dy] = [Math.cos(angle), Math.sin(angle)];
    for (let along = 0; along < long; along += 0.7) {
      const part = along / long;
      const half = wide * (1 - part) + 0.4;
      for (let across = -half; across <= half; across += 0.7) {
        grass[wrap(Math.round(y + dy * along + dx * across)) * size + wrap(Math.round(x + dx * along - dy * across))] = from + (to - from) * part;
      }
    }
  };
  for (let tuft = 0; tuft < 2600; tuft++) {
    const [x, y, turn, light] = [random() * size, random() * size, random() * 6.283, random()];
    const leaves = 4 + Math.floor(random() * 4);
    for (let i = 0; i < leaves; i++) leaf(x, y, turn + (i / leaves) * 6.283 + random() * 0.7, 13 + 14 * random(), 2.2, 0.66 + 0.06 * light, 0.86 + 0.14 * light);
  }
  for (let stone = 0; stone < 1500; stone++) {
    const [x, y, radius, light, flat] = [random() * size, random() * size, 1.6 + 5.5 * random() ** 3, random(), 0.65 + 0.35 * random()];
    for (let dy = -radius - 1; dy <= radius + 2; dy++) {
      for (let dx = -radius - 1; dx <= radius + 1; dx++) {
        const at = wrap(Math.round(y + dy)) * size + wrap(Math.round(x + dx));
        // Light above and its shadow below, so it lies on the ground.
        if (Math.hypot(dx, dy / flat) < radius) ground[at] = 0.8 + 0.17 * light + (dy < 0 ? 0.05 : -0.05);
        else if (Math.hypot(dx, (dy - 1.5) / flat) < radius) ground[at] = 0.62;
      }
    }
  }
  // Round heaps, the higher one always in front.
  for (const [many, least, more, high] of [[46, 90, 90, 1], [190, 34, 46, 0.86]] as const) {
    for (let puff = 0; puff < many; puff++) {
      const [x, y, radius] = [Math.floor(random() * size), Math.floor(random() * size), least + more * random()];
      const top = high * (0.72 + 0.28 * random());
      for (let dy = -Math.ceil(radius); dy <= radius; dy++) {
        for (let dx = -Math.ceil(radius); dx <= radius; dx++) {
          const far = (dx * dx + dy * dy) / (radius * radius);
          if (far >= 1) continue;
          const at = wrap(y + dy) * size + wrap(x + dx);
          // Lit from one side.
          puffs[at] = Math.max(puffs[at]!, top * Math.sqrt(1 - far) * (0.86 - (0.14 * (dx + dy)) / radius));
        }
      }
    }
  }
  return texture(size, true, (i, x, y) => {
    const small = (y >> 2) * 256 + (x >> 2);
    return [grass[i]!, ground[i]!, puffs[i]!, 0.66 + 0.34 * plainRough[small]! + 0.3 * (plainFine[small]! - 0.5)];
  });
}

/** How much of the road's length one picture covers. 100 m must be a whole number of them. */
export const ROAD_PICTURE_M = 12.5;

type Rgb = readonly [number, number, number];
interface Surface {
  base: Rgb;
  /** How uneven it is. */
  rough: number;
  edge?: Rgb;
  middle?: Rgb;
  /** A second line beside the middle one instead of dashes. */
  isDouble?: true;
  extra?: (side: number, along: number, x: number) => { color: Rgb; much: number } | null;
}
const PAINT: Rgb = [0.93, 0.92, 0.87];
const ASPHALT: Rgb = [0.36, 0.362, 0.374];

/** What the road is made of in each world. `side` is the distance from its middle. */
const SURFACES: Record<ThemeName, Surface> = {
  mountain: { base: ASPHALT, rough: 1, edge: PAINT, middle: PAINT },
  coast: { base: ASPHALT, rough: 1, edge: PAINT, middle: PAINT },
  // A track of earth. The grass between the wheels is drawn in surface.ts.
  forest: {
    base: [0.50, 0.39, 0.27], rough: 1.1,
  },
  // Broad soft arrows show the way.
  kart: {
    base: [0.50, 0.47, 0.60], rough: 0.35, edge: [1, 1, 1],
    extra: (side, along) => {
      const point = (along + side * 0.8) % (ROAD_PICTURE_M / 2);
      return { color: [0.60, 0.57, 0.71], much: side < 2.6 ? line(point, 3, 0.8) : 0 };
    },
  },
  // Large flat stones.
  platformer: {
    base: [0.87, 0.74, 0.52], rough: 0.5,
    extra: (side, along, x) => {
      const row = Math.floor(along / (ROAD_PICTURE_M / 8));
      const joint = Math.max(line(along % (ROAD_PICTURE_M / 8), 0.05, 0.06), line((x + 4 + (row % 2) * 0.8) % 1.6, 0.05, 0.06));
      return { color: side > 3.5 ? [0.78, 0.55, 0.34] : [0.66, 0.52, 0.35], much: Math.max(joint * 0.8, side > 3.5 ? 0.9 : 0) };
    },
  },
  neon: { base: [0.12, 0.12, 0.17], rough: 0.5 },
  // Two rails for the tram, in light concrete.
  city: {
    base: [0.42, 0.42, 0.43], rough: 0.7, edge: PAINT,
    extra: (side) => {
      const rail = line(side, 0.98, 0.05);
      return rail > 0.02 ? { color: [0.78, 0.8, 0.83], much: rail } : { color: [0.60, 0.59, 0.57], much: side < 1.7 ? 0.85 : line(side, 0.98, 0.14) };
    },
  },
  plains: { base: [0.40, 0.39, 0.38], rough: 1.3, edge: PAINT, middle: [0.92, 0.72, 0.22], isDouble: true },
};

/** The surface of the road with its lines, for one world. */
export function roadTexture(theme: ThemeName) {
  const size = 1024;
  const [rough, fine] = [noise(size, 31, 8, 4), noise(size, 32, 256, 2)];
  const { base, rough: much, edge, middle, isDouble, extra } = SURFACES[theme];
  return texture(size, true, (i, px, py) => {
    const x = ((px + 0.5) / size - 0.5) * 8;
    const side = Math.abs(x);
    const along = ((py + 0.5) / size) * ROAD_PICTURE_M;
    // Two lighter tracks where wheels go.
    const track = Math.exp(-(((side - 1.9) / 0.55) ** 2)) * 0.035;
    const grain = fine[i]! > 0.66 ? 0.05 : fine[i]! < 0.32 ? -0.045 : 0;
    const change = (0.08 * (rough[i]! - 0.5) + 0.05 * (fine[i]! - 0.5) + grain) * much + track;
    let color = base.map((value) => value + change);
    const over = (paint: Rgb, part: number) => (color = color.map((value, k) => mixed(value, paint[k]!, part)));
    const more = extra?.(side, along, x);
    if (more) over(more.color.map((value) => value + change) as unknown as Rgb, more.much);
    const worn = 0.82 + 0.25 * (fine[i]! - 0.3);
    if (edge) over(edge, line(side, 3.55, 0.09) * worn);
    if (middle) over(middle, (isDouble ? line(side, 0.14, 0.05) : line(side, 0, 0.09) * line(along, 3, 1.7)) * worn);
    return [color[0]!, color[1]!, color[2]!, 1];
  });
}

/** What shines on the road of the neon city: its edges, and a dash in the middle. */
export function neonRoadTexture() {
  const size = 256;
  return texture(size, true, (_, px, py) => {
    const side = Math.abs(((px + 0.5) / size - 0.5) * 8);
    const along = ((py + 0.5) / size) * ROAD_PICTURE_M;
    const soft = (middle: number, wide: number) => Math.exp(-(((side - middle) / wide) ** 2));
    const [edge, dash] = [soft(3.6, 0.07) + 0.22 * soft(3.6, 0.5), (soft(0, 0.06) + 0.18 * soft(0, 0.4)) * line(along, 3, 1.4)];
    return [edge * 0.15 + dash, edge * 0.85 + dash * 0.25, edge + dash * 0.7, 1];
  });
}

/** The side of a deck. One picture is 4 m long and 4 m high. */
export function deckTexture(theme: ThemeName) {
  const size = 256;
  const [rough, fine] = [noise(size, 61, 6, 4), noise(size, 62, 48, 2)];
  return texture(size, true, (i, px, py) => {
    const [u, v] = [(px + 0.5) / size, (py + 0.5) / size];
    const change = 0.1 * (rough[i]! - 0.5) + 0.07 * (fine[i]! - 0.5);
    if (theme === "kart") return u < 0.5 ? [0.93 + change, 0.28 + change, 0.26 + change, 1] : [0.97, 0.96, 0.95, 1];
    if (theme === "platformer") {
      // Diamonds in two browns.
      const isLight = (Math.floor(2 * (u + v)) + Math.floor(2 * (u - v) + 8)) % 2 === 0;
      const [r, g, b] = isLight ? [0.86, 0.60, 0.36] : [0.72, 0.45, 0.26];
      return [r! + change, g! + change, b! + change, 1];
    }
    const joint = Math.max(line(u, 0, 0.004), line(u, 1, 0.004)) * 0.12;
    const grey = theme === "neon" ? 0.16 : 0.66;
    return [grey + change - joint, grey + change - joint, grey * (theme === "neon" ? 1.5 : 0.97) + change - joint, 1];
  });
}

const mixed = (a: number, b: number, part: number) => a + (b - a) * Math.min(1, Math.max(0, part));
/** 1 within `half` of the middle, with a soft edge. */
const line = (at: number, middle: number, half: number) => Math.min(1, Math.max(0, (half - Math.abs(at - middle)) / 0.03 + 0.5));

/** The white edge of the waves: solid at the water, torn towards the land. */
export function foamTexture() {
  const [rough, fine] = [noise(256, 41, 8, 5), noise(256, 42, 32, 3)];
  return texture(256, true, (i, x) => {
    const across = (x + 0.5) / 256;
    const band = Math.exp(-(((across - 0.62) / 0.1) ** 2)) + 0.6 * Math.exp(-(((across - 0.32) / 0.08) ** 2));
    return [1, 1, 1, band * Math.min(1, Math.max(0, (rough[i]! * 0.6 + fine[i]! * 0.4 - 0.36) * 5))];
  });
}
