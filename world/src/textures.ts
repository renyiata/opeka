import * as THREE from "three";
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

function texture(size: number, isColor: boolean, pixel: (i: number, x: number, y: number) => readonly [number, number, number, number]) {
  const data = new Uint8Array(size * size * 4);
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) data.set(pixel(y * size + x, x, y).map((value) => Math.round(255 * Math.min(1, Math.max(0, value)))), (y * size + x) * 4);
  const made = new THREE.DataTexture(data, size, size);
  made.wrapS = made.wrapT = THREE.RepeatWrapping;
  made.magFilter = THREE.LinearFilter;
  made.minFilter = THREE.LinearMipmapLinearFilter;
  made.generateMipmaps = true;
  made.anisotropy = 8;
  if (isColor) made.colorSpace = THREE.SRGBColorSpace;
  made.needsUpdate = true;
  return made;
}

/** Four different noises in one picture, for the clouds and the waves. */
export function noiseTexture() {
  const [a, b, c, d] = [noise(256, 11, 6, 5), noise(256, 12, 6, 5), noise(256, 13, 4, 5), noise(256, 14, 24, 3)];
  return texture(256, false, (i) => [a[i]!, b[i]!, c[i]!, d[i]!]);
}

/** Light and dark spots over the color of the land. */
export function landTexture() {
  const [rough, fine] = [noise(256, 21, 5, 5), noise(256, 22, 48, 3)];
  return texture(256, true, (i) => {
    const value = 0.66 + 0.34 * rough[i]! + 0.3 * (fine[i]! - 0.5);
    return [value, value, value, 1];
  });
}

/** How much of the road's length one picture covers. 100 m must be a whole number of them. */
export const ROAD_PICTURE_M = 12.5;

/** Asphalt with its edge lines and one dash of the middle line. */
export function roadTexture() {
  const size = 512;
  const [rough, fine] = [noise(size, 31, 8, 4), noise(size, 32, 128, 2)];
  return texture(size, true, (i, x, y) => {
    const side = Math.abs((x + 0.5) / size - 0.5) * 8;
    const along = ((y + 0.5) / size) * ROAD_PICTURE_M;
    // Two lighter tracks where wheels go.
    const track = Math.exp(-(((side - 1.9) / 0.55) ** 2)) * 0.035;
    const asphalt = 0.36 + 0.07 * (rough[i]! - 0.5) + 0.16 * (fine[i]! - 0.5) + track;
    const edge = line(side, 3.55, 0.09);
    const dash = line(side, 0, 0.09) * line(along, 3, 1.7);
    const paint = Math.max(edge, dash) * (0.82 + 0.25 * (fine[i]! - 0.3));
    const [r, g, b] = [0.93, 0.92, 0.87];
    return [mixed(asphalt, r, paint), mixed(asphalt * 1.005, g, paint), mixed(asphalt * 1.04, b, paint), 1];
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
